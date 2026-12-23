package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.time.LocalDateTime

/** Legacy member-side guest registration: closed under self-booking, otherwise members only, no renames. */
@SpringBootTest(
    properties = [
        "boardbuddy.feature-flags.environment=staging",
        "boardbuddy.background-jobs.enabled=false",
        "boardbuddy.auth.phone-verification.required=true",
        "boardbuddy.auth.phone-verification.min-request-interval-seconds=0",
        "boardbuddy.auth.phone-verification.max-requests-per-day=3"
    ]
)
@AutoConfigureMockMvc
class LegacyGuestApiIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("legacy_guest_api")

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var objectMapper: ObjectMapper
    @Autowired private lateinit var jwtService: FoundationJwtService
    @Autowired private lateinit var accountRepository: AccountRepository
    @Autowired private lateinit var profileRepository: AccountProfileRepository
    @Autowired private lateinit var crewRepository: CoreCrewRepository
    @Autowired private lateinit var membershipRepository: CrewMembershipRepository
    @Autowired private lateinit var guestRepository: ReservationGuestRepository
    @Autowired private lateinit var phoneIdentities: VerifiedPhoneIdentityRepository
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var flags: FeatureFlags
    @MockitoBean private lateinit var sender: PhoneVerificationSender

    // The staging environment defaults release flags on; the legacy flow only exists while it is off.
    @BeforeEach
    fun legacyMode() = setSelfBooking(false)

    @AfterEach
    fun resetFlag() {
        jdbc.update("DELETE FROM feature_flags WHERE flag_key='season-guest-self-booking'")
        flags.cache.expire()
    }

    private fun setSelfBooking(enabled: Boolean) {
        jdbc.update(
            "INSERT INTO feature_flags (flag_key,enabled) VALUES ('season-guest-self-booking',?) ON DUPLICATE KEY UPDATE enabled=?",
            enabled, enabled
        )
        flags.cache.expire()
    }

    private fun bearer(account: Account) = "Bearer ${jwtService.generateAccessToken(account.id)}"

    private fun account(name: String): Account {
        val account = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        profileRepository.save(AccountProfile(account = account, displayName = name, gender = ProfileGender.MALE))
        return account
    }

    private fun member(name: String): Account {
        val account = account(name)
        val crew = crewRepository.save(
            CoreCrew(
                name = "$name Crew", status = CrewStatus.ACTIVE, seasonHouseActive = true,
                dailyCapacity = 5, capacityLimited = true, reservationPeriodLimitDays = 30,
                crewPinHash = "hash", crewPin = "1234"
            )
        )
        membershipRepository.save(
            CrewMembership(
                crew = crew, account = account, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now().minusDays(3)
            )
        )
        return account
    }

    private fun json(path: String, who: Account, body: String): ResultActions = mockMvc.perform(
        post(path).header("Authorization", bearer(who)).contentType(MediaType.APPLICATION_JSON).content(body)
    )

    private fun start(who: Account, phone: String): ResultActions =
        json("/api/guests/phone-verifications", who, """{"phoneNumber":"$phone"}""")

    /** Returns the challenge id and the code the mocked SMS sender received. */
    private fun startOk(who: Account, phone: String): Pair<String, String> {
        val response = start(who, phone).andExpect(status().isAccepted).andReturn().response
        val challengeId = objectMapper.readTree(response.contentAsString).path("data").path("challengeId").asText()
        val codes = argumentCaptor<String>()
        verify(sender, atLeastOnce()).sendVerificationCode(argumentCaptor<String>().capture(), codes.capture())
        return challengeId to codes.lastValue
    }

    private fun confirm(who: Account, challengeId: String, code: String, name: String): ResultActions =
        json("/api/guests/phone-verifications/$challengeId/confirm", who, """{"name":"$name","code":"$code"}""")

    @Test
    fun selfBookingClosesEveryLegacyEndpoint() {
        val host = member("Closed Host")
        setSelfBooking(true)
        start(host, "010-2100-0001").andExpect(status().isNotFound)
        confirm(host, "missing", "123456", "Guest").andExpect(status().isNotFound)
        json("/api/guests", host, """{"name":"Guest","phoneNumber":"010-2100-0001"}""").andExpect(status().isNotFound)
        // A closed endpoint answers the same way whatever the body holds.
        for (path in listOf("/api/guests", "/api/guests/phone-verifications", "/api/guests/phone-verifications/x/confirm")) {
            json(path, host, "{}").andExpect(status().isNotFound)
        }
    }

    @Test
    fun anInvalidBodyGetsAPlainKoreanMessage() {
        val host = member("Typo Host")
        json("/api/guests/phone-verifications", host, "{}")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.message").value("입력한 정보를 다시 확인해 주세요."))
    }

    @Test
    fun onlyActiveCrewMembersMayUseTheLegacyFlow() {
        val outsider = account("Outsider")
        start(outsider, "010-2100-0002").andExpect(status().isForbidden)
        json("/api/guests", outsider, """{"name":"Guest","phoneNumber":"010-2100-0002"}""").andExpect(status().isForbidden)
    }

    @Test
    fun registrationWithoutOtpNeverRevealsOrRenamesAnExistingGuest() {
        val first = member("First Host")
        val second = member("Second Host")
        val (challengeId, code) = startOk(first, "010-2100-0003")
        val guestId = objectMapper.readTree(
            confirm(first, challengeId, code, "Kim Guest").andExpect(status().isOk).andReturn().response.contentAsString
        ).path("data").path("id").asLong()

        // A known and an unknown number get the same answer without an OTP, and nothing is renamed.
        json("/api/guests", second, """{"name":"Renamed","phoneNumber":"010-2100-0003"}""").andExpect(status().isBadRequest)
        json("/api/guests", second, """{"name":"Renamed","phoneNumber":"010-2100-0099"}""").andExpect(status().isBadRequest)
        json("/api/guests", second, """{"name":"Bad Phone","phoneNumber":"invalid"}""").andExpect(status().isBadRequest)
        assertThat(guestRepository.findById(guestId).orElseThrow().name).isEqualTo("Kim Guest")

        // Even a verified re-registration keeps the first name.
        val (again, againCode) = startOk(second, "010-2100-0003")
        confirm(second, again, againCode, "Renamed")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.id").value(guestId))
            .andExpect(jsonPath("$.data.name").value("Kim Guest"))
    }

    @Test
    fun aChallengeBelongsToTheMemberWhoRequestedIt() {
        val owner = member("Owner Host")
        val other = member("Other Host")
        val (challengeId, code) = startOk(owner, "010-2100-0004")
        confirm(other, challengeId, code, "Taken").andExpect(status().isBadRequest)
        // The account phone flow cannot consume a guest challenge either.
        json("/api/accounts/phone-verifications/$challengeId/confirm", owner, """{"code":"$code"}""")
            .andExpect(status().is4xxClientError)
        assertThat(phoneIdentities.findByAccountId(owner.id!!)).isEmpty()
        confirm(owner, challengeId, code, "Owner Guest").andExpect(status().isOk)
    }

    @Test
    fun guestConfirmationAndRegistrationPersistTheSameFailureBudget() {
        val host = member("Verification Host")
        val phone = "010-2100-0012"
        val (challengeId, code) = startOk(host, phone)
        val otherCode = if (code == "123456") "654321" else "123456"
        confirm(host, challengeId, otherCode, "Guest").andExpect(status().isBadRequest)
        json("/api/guests", host, """{"name":"Guest","phoneNumber":"$phone","challengeId":"$challengeId","verificationCode":"$otherCode"}""")
            .andExpect(status().isBadRequest)
        assertThat(jdbc.queryForObject("SELECT failed_attempts FROM phone_verification_challenges WHERE id=?",
            Int::class.java, challengeId)).isEqualTo(2)
        confirm(host, challengeId, code, "Guest").andExpect(status().isOk)
    }

    @Test
    fun aMemberCannotFanOutSmsAcrossManyNumbers() {
        val host = member("Busy Host")
        for (i in 1..3) start(host, "010-2200-000$i").andExpect(status().isAccepted)
        start(host, "010-2200-0009").andExpect(status().isBadRequest)
        // Another member keeps an independent budget.
        start(member("Calm Host"), "010-2200-0010").andExpect(status().isAccepted)
    }
}
