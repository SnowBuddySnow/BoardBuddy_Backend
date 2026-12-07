package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.atLeastOnce
import org.mockito.kotlin.verify
import org.springframework.test.context.bean.override.mockito.MockitoBean
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import org.assertj.core.api.Assertions.assertThat
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import com.boardbuddy.boardbuddyserver.support.concurrentRequests
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.LocalDateTime

@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
class ReservationAndGuestApiIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("reservation_guest_api")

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
    @Autowired private lateinit var reservationDayRepository: ReservationDayRepository
    @Autowired private lateinit var bookingRepository: ReservationBookingRepository
    @Autowired private lateinit var phoneIdentities: VerifiedPhoneIdentityRepository
    @MockitoBean private lateinit var phoneVerificationSender: PhoneVerificationSender

    private fun verifyAndRegisterGuest(bearerHeader: String, name: String, phone: String): Long {
        val startResult = mockMvc.perform(
            post("/api/guests/phone-verifications")
                .header("Authorization", bearerHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"phoneNumber":"$phone"}""")
        )
            .andExpect(status().isAccepted)
            .andReturn()
        val challengeId = objectMapper.readTree(startResult.response.contentAsString).path("data").path("challengeId").asText()
        val phoneCaptor = argumentCaptor<String>()
        val codeCaptor = argumentCaptor<String>()
        verify(phoneVerificationSender, atLeastOnce()).sendVerificationCode(phoneCaptor.capture(), codeCaptor.capture())
        val code = codeCaptor.lastValue

        val confirmResult = mockMvc.perform(
            post("/api/guests/phone-verifications/$challengeId/confirm")
                .header("Authorization", bearerHeader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"$name","code":"$code"}""")
        )
            .andExpect(status().isOk)
            .andReturn()
        return objectMapper.readTree(confirmResult.response.contentAsString).path("data").path("id").asLong()
    }

    private fun bearer(account: Account): String = "Bearer ${jwtService.generateAccessToken(account.id)}"

    private fun createAccount(name: String, gender: ProfileGender = ProfileGender.MALE): Account {
        val account = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        profileRepository.save(AccountProfile(account = account, displayName = name, gender = gender))
        return account
    }

    @Test
    fun guestRegistrationRequiresPhoneOtpNormalizesPhoneAndIsIdempotent() {
        val member = createAccount("Host")

        // Unverified guest registration without OTP challenge is rejected (1.5)
        mockMvc.perform(
            post("/api/guests")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"  Kim Guest ","phoneNumber":"010-1234-5678"}""")
        ).andExpect(status().isBadRequest)

        val guestId = verifyAndRegisterGuest(bearer(member), "  Kim Guest ", "010-1234-5678")

        // Once phone-verified, repeat lookup/registration with formatting variants is idempotent
        mockMvc.perform(
            post("/api/guests")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Kim Guest","phoneNumber":"010 1234 5678"}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.id").value(guestId))
            .andExpect(jsonPath("$.data.phoneNumber").value("+821012345678"))

        mockMvc.perform(
            post("/api/guests")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Bad Phone","phoneNumber":"invalid"}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun reservationCapacityWaitlistPromotionTeachingAndManagementFlow() {
        val captain = createAccount("Captain")
        val applicants = listOf(createAccount("Member One"), createAccount("Member Two", ProfileGender.FEMALE))

        val crew = crewRepository.save(
            CoreCrew(
                name = "Season House Crew",
                status = CrewStatus.ACTIVE,
                seasonHouseActive = true,
                teachingEnabled = true,
                dailyCapacity = 1,
                capacityLimited = true,
                reservationPeriodLimitDays = 30,
                crewPinHash = "hash",
                crewPin = "4321"
            )
        )
        val joinedAt = LocalDateTime.now().minusDays(10)
        membershipRepository.save(
            CrewMembership(
                crew = crew, account = captain, role = CrewRole.CREW_CAPTAIN,
                managerAccess = true, status = CrewMembershipStatus.ACTIVE, joinedAt = joinedAt
            )
        )
        for (account in applicants) {
            membershipRepository.save(
                CrewMembership(
                    crew = crew, account = account, role = CrewRole.CREW_MEMBER,
                    status = CrewMembershipStatus.ACTIVE, joinedAt = joinedAt
                )
            )
        }

        val targetDate = LocalDate.now().plusDays(5)
        reservationDayRepository.save(ReservationDay(seasonHouse = crew.requireActiveSeasonHouse(), reservationDate = targetDate))

        val results = concurrentRequests(applicants.map { account ->
            {
                val response = mockMvc.perform(
                    post("/api/crews/${crew.id}/reservations")
                        .header("Authorization", bearer(account))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""{"dates":["$targetDate"],"stayPolicyVersion":1}""")
                ).andExpect(status().isCreated).andReturn().response
                account to objectMapper.readTree(response.contentAsString)
                    .path("data").path("results").path(0)
            }
        })
        assertThat(results.map { (_, result) -> result.path("status").stringValue() })
            .containsExactlyInAnyOrder("CONFIRMED", "WAITING")
        val (confirmedMember, confirmed) = results.single { (_, result) -> result.path("status").stringValue() == "CONFIRMED" }
        val (waitlistedMember, waiting) = results.single { (_, result) -> result.path("status").stringValue() == "WAITING" }
        val confirmedId = confirmed.path("reservationId").asLong()
        val waitlistedId = waiting.path("reservationId").asLong()
        assertThat(waiting.path("waitlistPosition").asInt()).isEqualTo(1)

        val replay = mockMvc.perform(
            post("/api/crews/${crew.id}/reservations")
                .header("Authorization", bearer(waitlistedMember))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"dates":["$targetDate"],"stayPolicyVersion":1}""")
        ).andExpect(status().isCreated).andReturn().response
        val replayResult = objectMapper.readTree(replay.contentAsString).path("data").path("results").path(0)
        assertThat(replayResult.path("success").asBoolean()).isTrue()
        assertThat(replayResult.path("reservationId").asLong()).isEqualTo(waitlistedId)
        assertThat(replayResult.path("waitlistPosition").asInt()).isEqualTo(1)

        // Both calendar APIs use the participant's profile, including when another member views it.
        for (suffix in listOf("days/$targetDate", "days")) {
            val response = mockMvc.perform(
                get("/api/crews/${crew.id}/reservations/$suffix")
                    .param("from", targetDate.toString()).param("to", targetDate.toString())
                    .header("Authorization", bearer(captain))
            ).andExpect(status().isOk).andReturn().response
            val data = objectMapper.readTree(response.contentAsString).path("data")
            val day = if (suffix == "days") data.path(0) else data
            assertThat(day.path("bookable").asBoolean()).isTrue()
            assertThat(day.path("cancellable").asBoolean()).isTrue()
            assertThat(day.path("opensAt").isNull).isTrue()
            assertThat(day.path("unavailableReason").isNull).isTrue()
            val reservations = day.path("reservations").associateBy { it.path("participantAccountId").asLong() }
            assertThat(reservations[applicants[0].id]!!.path("participantName").stringValue()).isEqualTo("Member One")
            assertThat(reservations[applicants[0].id]!!.path("participantGender").stringValue()).isEqualTo("MALE")
            assertThat(reservations[applicants[1].id]!!.path("participantName").stringValue()).isEqualTo("Member Two")
            assertThat(reservations[applicants[1].id]!!.path("participantGender").stringValue()).isEqualTo("FEMALE")
        }

        mockMvc.perform(
            post("/api/crews/${crew.id}/reservations/$confirmedId/teaching")
                .header("Authorization", bearer(confirmedMember))
        ).andExpect(status().isOk)
        mockMvc.perform(
            delete("/api/crews/${crew.id}/reservations/$confirmedId/teaching")
                .header("Authorization", bearer(confirmedMember))
        ).andExpect(status().isOk)

        val memberMemoBody = """{"paymentStatus":null,"managerMemo":"Confirmed check-in note"}"""
        mockMvc.perform(
            patch("/api/crews/${crew.id}/reservations/$confirmedId/management")
                .header("Authorization", bearer(confirmedMember))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberMemoBody)
        ).andExpect(status().isBadRequest)

        // A stay without a pass fee has nothing to collect, so payment cannot be confirmed until a fee is set.
        mockMvc.perform(
            patch("/api/crews/${crew.id}/reservations/$confirmedId/management")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"paymentStatus":"PAID"}""")
        ).andExpect(status().isBadRequest)
        mockMvc.perform(
            put("/api/crews/${crew.id}/season-house/charges")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"chargeKind":"STAY_USAGE_FEE","reservationId":$confirmedId,"amountKrw":15000,"paymentStatus":"UNPAID"}""")
        ).andExpect(status().isOk)

        // 1.3: Regular crew members can also record per-reservation actual usage fee (실제 이용금)
        mockMvc.perform(
            patch("/api/crews/${crew.id}/reservations/$confirmedId/management")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"paymentStatus":"PAID","managerMemo":"Actual usage fee paid"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.paymentStatus").value("PAID"))

        mockMvc.perform(
            patch("/api/crews/${crew.id}/reservations/$confirmedId/management")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberMemoBody)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.managerMemo").value("Confirmed check-in note"))

        mockMvc.perform(
            get("/api/crews/${crew.id}/reservations/days")
                .param("from", targetDate.toString())
                .param("to", targetDate.toString())
                .header("Authorization", bearer(confirmedMember))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].confirmedCount").value(1))
            .andExpect(jsonPath("$.data[0].waitingCount").value(1))

        mockMvc.perform(
            delete("/api/crews/${crew.id}/reservations/$confirmedId")
                .header("Authorization", bearer(confirmedMember))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("CANCELED"))

        val promoted = bookingRepository.findById(waitlistedId).orElseThrow()
        assertThat(promoted.status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(promoted.participantAccount?.id).isEqualTo(waitlistedMember.id)
    }

    @Test
    fun crewCanToggleSeasonHouseGuestAndDefaultIsEnabled() {
        val captain = createAccount("Guest Toggle Captain")
        val member = createAccount("Guest Toggle Member")
        val crew = crewRepository.save(
            CoreCrew(
                name = "Guest Toggle Crew",
                status = CrewStatus.ACTIVE,
                seasonHouseActive = true,
                dailyCapacity = 5,
                capacityLimited = true,
                reservationPeriodLimitDays = 30,
                crewPinHash = "hash",
                crewPin = "5678"
            )
        )
        val joinedAt = LocalDateTime.now().minusDays(5)
        membershipRepository.save(
            CrewMembership(
                crew = crew, account = captain, role = CrewRole.CREW_CAPTAIN,
                managerAccess = true, status = CrewMembershipStatus.ACTIVE, joinedAt = joinedAt
            )
        )
        membershipRepository.save(
            CrewMembership(
                crew = crew, account = member, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = joinedAt
            )
        )

        // Default is enabled
        mockMvc.perform(
            get("/api/crews/${crew.id}")
                .header("Authorization", bearer(member))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.seasonHouseGuestEnabled").value(true))

        val guestId = verifyAndRegisterGuest(bearer(member), "Toggle Guest", "010-9999-8888")

        // Disable season house guest bookings
        mockMvc.perform(
            put("/api/crews/${crew.id}/season-house/policy")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"guestEnabled":false}""")
        ).andExpect(status().isOk)

        mockMvc.perform(
            get("/api/crews/${crew.id}")
                .header("Authorization", bearer(member))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.seasonHouseGuestEnabled").value(false))

        val targetDate = LocalDate.now().plusDays(4)
        mockMvc.perform(
            post("/api/crews/${crew.id}/reservations")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"dates":["$targetDate"],"guestId":$guestId,"stayPolicyVersion":1}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.results[0].success").value(false))
            .andExpect(jsonPath("$.data.results[0].message").value("시즌방 게스트 예약이 비활성화된 크루입니다."))

        // Re-enable season house guest bookings
        mockMvc.perform(
            put("/api/crews/${crew.id}/season-house/policy")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"guestEnabled":true}""")
        ).andExpect(status().isOk)

        mockMvc.perform(
            post("/api/crews/${crew.id}/reservations")
                .header("Authorization", bearer(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"dates":["$targetDate"],"guestId":$guestId,"stayPolicyVersion":1}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.results[0].success").value(true))
            .andExpect(jsonPath("$.data.results[0].status").value("CONFIRMED"))
    }

    private fun textOrNull(node: tools.jackson.databind.JsonNode): String? =
        if (node.isNull || node.isMissingNode) null else node.stringValue()

    @Test
    fun managersSeeAPhoneNumberOnlyForStaysTheMemberAgreedToShare() {
        val captain = createAccount("Phone Captain")
        val once = createAccount("Once Sharer")
        val always = createAccount("Always Sharer", ProfileGender.FEMALE)
        val silent = createAccount("Silent Member")
        val crew = crewRepository.save(
            CoreCrew(
                name = "Phone Sharing Crew", status = CrewStatus.ACTIVE, seasonHouseActive = true,
                dailyCapacity = 10, capacityLimited = true, reservationPeriodLimitDays = 30,
                crewPinHash = "hash", crewPin = "5678"
            )
        )
        val joinedAt = LocalDateTime.now().minusDays(10)
        membershipRepository.save(CrewMembership(crew = crew, account = captain, role = CrewRole.CREW_CAPTAIN,
            managerAccess = true, status = CrewMembershipStatus.ACTIVE, joinedAt = joinedAt))
        listOf(once to "01011112222", always to "01033334444", silent to "01055556666").forEach { (account, phone) ->
            membershipRepository.save(CrewMembership(crew = crew, account = account, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = joinedAt))
            phoneIdentities.save(VerifiedPhoneIdentity(account = account, normalizedPhoneNumber = phone, verifiedAt = joinedAt))
        }
        val targetDate = LocalDate.now().plusDays(6)
        reservationDayRepository.save(ReservationDay(seasonHouse = crew.requireActiveSeasonHouse(), reservationDate = targetDate))

        mockMvc.perform(
            put("/api/users/me/phone-sharing").header("Authorization", bearer(always))
                .contentType(MediaType.APPLICATION_JSON).content("""{"always":true}""")
        ).andExpect(status().isOk).andExpect(jsonPath("$.data.always").value(true))
        mockMvc.perform(get("/api/users/me").header("Authorization", bearer(always)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.phoneSharingAlways").value(true))

        for ((account, consent) in listOf(once to true, always to false, silent to false)) {
            mockMvc.perform(
                post("/api/crews/${crew.id}/reservations").header("Authorization", bearer(account))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"dates":["$targetDate"],"stayPolicyVersion":1,"phoneSharingConsent":$consent}""")
            ).andExpect(status().isCreated)
        }

        fun phonesSeenBy(viewer: Account): Map<Long, String?> {
            val response = mockMvc.perform(
                get("/api/crews/${crew.id}/reservations/days/$targetDate").header("Authorization", bearer(viewer))
            ).andExpect(status().isOk).andReturn().response
            return objectMapper.readTree(response.contentAsString).path("data").path("reservations")
                .associate { it.path("participantAccountId").asLong() to textOrNull(it.path("participantPhoneNumber")) }
        }

        assertThat(phonesSeenBy(captain)).containsExactlyInAnyOrderEntriesOf(
            mapOf(once.id!! to "01011112222", always.id!! to "01033334444", silent.id!! to null)
        )
        assertThat(phonesSeenBy(silent).values).containsOnlyNulls()

        val members = mockMvc.perform(get("/api/operations/crews/${crew.id}/members").header("Authorization", bearer(captain)))
            .andExpect(status().isOk).andReturn().response
        val memberPhones = objectMapper.readTree(members.contentAsString).path("data")
            .associate { it.path("accountId").asLong() to textOrNull(it.path("phoneNumber")) }
        assertThat(memberPhones[always.id]).isEqualTo("01033334444")
        assertThat(memberPhones[once.id]).isNull()
        assertThat(memberPhones[silent.id]).isNull()
    }
}
