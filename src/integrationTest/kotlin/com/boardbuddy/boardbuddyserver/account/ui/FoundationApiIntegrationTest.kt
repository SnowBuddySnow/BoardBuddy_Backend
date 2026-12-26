package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SchoolAlias
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailDomain
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.domain.SignupPolicy
import com.boardbuddy.boardbuddyserver.account.infrastructure.SignupPolicyRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderClient
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderUserInfo
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolAliasRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailDomainRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.LocalDateTime

// Exercise the reopened release default; a separate suite checks the emergency hold.
@SpringBootTest
@AutoConfigureMockMvc
class FoundationApiIntegrationTest {

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var objectMapper: ObjectMapper

    @Autowired
    private lateinit var accountRepository: AccountRepository

    @Autowired
    private lateinit var accountProfileRepository: AccountProfileRepository

    @Autowired
    private lateinit var crewRepository: CoreCrewRepository

    @Autowired
    private lateinit var crewMembershipRepository: CrewMembershipRepository

    @Autowired
    private lateinit var reservationDayRepository: ReservationDayRepository

    @Autowired
    private lateinit var schoolRepository: SchoolRepository

    @Autowired
    private lateinit var schoolAliasRepository: SchoolAliasRepository

    @Autowired
    private lateinit var schoolEmailDomainRepository: SchoolEmailDomainRepository

    @Autowired
    private lateinit var jwtService: FoundationJwtService

    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
    private lateinit var requestMappings: org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping

    @Test
    fun checkedInHttpContractMatchesActualSpringMappings() {
        val actual = requestMappings.handlerMethods.keys.flatMap { info ->
            (info.pathPatternsCondition?.patternValues ?: emptySet()).filter { it.startsWith("/api/") }.flatMap { path ->
                info.methodsCondition.methods.map { method -> "${method.name} $path" }
            }
        }.distinct().sorted()
        val nodes = objectMapper.readTree(java.nio.file.Files.readString(java.nio.file.Path.of("docs/contracts/http-routes.json"))).path("routes")
        val snapshot = (0 until nodes.size()).map { nodes[it].asString() }
        assertThat(actual).containsExactlyElementsOf(snapshot)
    }

    @Autowired
    private lateinit var verifiedPhoneIdentityRepository: VerifiedPhoneIdentityRepository

    @MockitoBean
    private lateinit var oauthProviderClient: OAuthProviderClient

    @MockitoBean
    private lateinit var developerAccess: SchoolManagementDeveloperAccess

    @Autowired
    private lateinit var signupPolicyRepository: SignupPolicyRepository

    @Test
    fun configuredWebOriginCanSendCredentialedApiRequests() {
        mockMvc.perform(
            options("/api/auth/social/kakao")
                .header("Origin", "https://stg.boardbuddy.kr")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Authorization, Content-Type")
        )
            .andExpect(status().isOk)
            .andExpect(header().string("Access-Control-Allow-Origin", "https://stg.boardbuddy.kr"))
            .andExpect(header().string("Access-Control-Allow-Credentials", "true"))
    }

    @Test
    fun appConfigIsPublicAndImposesNoUpdateUntilVersionsAreConfigured() {
        mockMvc.perform(get("/api/app-config"))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "max-age=60, public"))
            .andExpect(jsonPath("$.data.ios.minimumVersion").doesNotExist())
            .andExpect(jsonPath("$.data.android.minimumVersion").doesNotExist())
            .andExpect(jsonPath("$.data.maintenance.active").value(false))
            .andExpect(jsonPath("$.data.pushEnabled").value(false))

        // A stale or invalid token left on the device must not block the release policy.
        mockMvc.perform(get("/api/app-config").header("Authorization", "Bearer not-a-valid-token"))
            .andExpect(status().isOk)
    }

    @Test
    fun actuatorInfoExposesTheDeployedRevision() {
        mockMvc.perform(get("/actuator/info"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.revision").value("integration-test-revision"))
    }

    @Test
    fun prometheusMetricsRequireTheDedicatedScrapeToken() {
        mockMvc.perform(get("/actuator/prometheus"))
            .andExpect(status().isUnauthorized)

        mockMvc.perform(
            get("/actuator/prometheus")
                .header("Authorization", "Bearer integration-test-metrics-token")
        )
            .andExpect(status().isOk)
    }

    @Test
    fun unknownWebOriginIsRejected() {
        mockMvc.perform(
            options("/api/auth/refresh")
                .header("Origin", "https://untrusted.example")
                .header("Access-Control-Request-Method", "POST")
        )
            .andExpect(status().isForbidden)
    }

    @Test
    fun accountRequestLifecyclePersistsThroughControllerServiceAndMySql() {
        signupPolicyRepository.saveAndFlush(SignupPolicy(regularEnabled = true))
        `when`(oauthProviderClient.fetchUserInfo(SocialLoginProvider.KAKAO, "provider-access-token"))
            .thenReturn(
                OAuthProviderUserInfo(
                    SocialLoginProvider.KAKAO,
                    "kakao-api-1",
                    "api@example.com",
                    "https://example.com/p.png"
                )
            )

        val socialResponse = mockMvc.perform(
            post("/api/auth/social/kakao")
                .header("Authorization", bearer("provider-access-token"))
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.status").value("PENDING_PROFILE"))
            .andExpect(jsonPath("$.data.accountCode").value(Matchers.matchesPattern("US-[0-9A-HJKMNP-TV-Z]{8}")))
            .andReturn()
            .response
            .contentAsString

        mockMvc.perform(
            post("/api/accounts/social")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
        )
            .andExpect(status().isUnauthorized)

        val socialJson = objectMapper.readTree(socialResponse)
        val accountId = socialJson.path("data").path("accountId").asLong()
        val accessToken = socialJson.path("data").path("accessToken").asText()
        val pendingAccount = accountRepository.findById(accountId).orElseThrow()
        verifiedPhoneIdentityRepository.saveAndFlush(
            VerifiedPhoneIdentity(
                account = pendingAccount,
                normalizedPhoneNumber = "+821011112222",
                verifiedAt = LocalDateTime.now()
            )
        )

        val profilePayload = objectMapper.writeValueAsString(
            mapOf(
                "displayName" to "Api Member",
                "email" to "member@example.com",
                "gender" to "MALE",
                "phoneNumber" to "010-1111-2222"
            )
        )

        val profileResponse = mockMvc.perform(
            put("/api/accounts/{accountId}/profile", accountId)
                .header("Authorization", bearer(accessToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(profilePayload)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.accountId").value(accountId))
            .andExpect(jsonPath("$.data.displayName").value("Api Member"))
            .andExpect(jsonPath("$.data.refreshToken").isNotEmpty)
            .andReturn()
            .response
            .contentAsString

        val refreshToken = objectMapper.readTree(profileResponse).path("data").path("refreshToken").asText()
        mockMvc.perform(
            post("/api/auth/refresh")
                .header("Authorization", bearer(refreshToken))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.accessToken").isNotEmpty)
            .andExpect(jsonPath("$.data.refreshToken").isNotEmpty)

        mockMvc.perform(
            get("/api/users/me")
                .header("Authorization", bearer(accessToken))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.userId").value(accountId))
            .andExpect(jsonPath("$.data.name").value("Api Member"))
            .andExpect(jsonPath("$.data.userType").value("REGULAR"))

        assertThat(accountRepository.findById(accountId)).get()
            .extracting(Account::status)
            .isEqualTo(AccountStatus.ACTIVE)
        assertThat(accountProfileRepository.findById(accountId)).isPresent
    }

    @Test
    fun personalDataExportIncludesCrewHistoryAndMemberCanLeaveCrew() {
        val account = accountRepository.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val crew = crewRepository.saveAndFlush(
            CoreCrew(
                name = "Personal Export Crew",
                status = CrewStatus.ACTIVE,
                dailyCapacity = 1,
                capacityLimited = false,
                reservationPeriodLimitDays = 0,
                crewPin = "1234",
                crewPinHash = "hash"
            )
        )
        val membership = crewMembershipRepository.saveAndFlush(
            CrewMembership(
                account = account,
                crew = crew,
                role = CrewRole.CREW_MEMBER,
                managerAccess = true,
                status = CrewMembershipStatus.ACTIVE,
                joinedAt = LocalDateTime.now().minusDays(1)
            )
        )

        mockMvc.perform(
            get("/api/users/me/personal-data")
                .header("Authorization", bearer(account))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.account.accountId").value(account.id))
            .andExpect(jsonPath("$.data.crewMemberships[0].crewCode").value(crew.publicCode))
            .andExpect(jsonPath("$.data.crewMemberships[0].status").value("ACTIVE"))

        mockMvc.perform(
            delete("/api/crews/{crewId}/membership", crew.id)
                .header("Authorization", bearer(account))
        )
            .andExpect(status().isOk)

        val departed = crewMembershipRepository.findById(membership.id!!).orElseThrow()
        assertThat(departed.status).isEqualTo(CrewMembershipStatus.LEFT)
        assertThat(departed.managerAccess).isFalse()
        assertThat(departed.leftAt).isNotNull()

        mockMvc.perform(
            get("/api/users/me/personal-data")
                .header("Authorization", bearer(account))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.crewMemberships[0].status").value("LEFT"))
            .andExpect(jsonPath("$.data.crewMemberships[0].leftAt").isNotEmpty)
    }

    @Test
    fun developerCanCompleteAndCleanupDisposableSignupAuditThroughProductionRoutes() {
        val developer = accountRepository.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val school = schoolRepository.saveAndFlush(School(name = "Signup Audit University", active = true))
        `when`(developerAccess.isDeveloper(developer.id)).thenReturn(true)

        val auditResponse = mockMvc.perform(
            post("/api/admin/signup-audits")
                .header("Authorization", bearer(developer))
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.accessToken").isNotEmpty)
            .andExpect(jsonPath("$.data.phoneNumber").value(Matchers.matchesPattern("0109\\d{7}")))
            .andReturn()
            .response
            .contentAsString

        val auditJson = objectMapper.readTree(auditResponse).path("data")
        val auditAccountId = auditJson.path("accountId").asLong()
        val auditAccessToken = auditJson.path("accessToken").asText()
        val auditPhoneNumber = auditJson.path("phoneNumber").asText()

        mockMvc.perform(
            get("/api/schools")
                .header("Authorization", bearer(auditAccessToken))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data[?(@.id == ${school.id})]").exists())

        val profilePayload = objectMapper.writeValueAsString(
            mapOf(
                "userType" to "KUSBF",
                "displayName" to "Signup Audit",
                "email" to null,
                "schoolId" to school.id,
                "studentNumber" to "AUDIT-$auditAccountId",
                "gender" to "MALE",
                "phoneNumber" to auditPhoneNumber
            )
        )
        mockMvc.perform(
            put("/api/accounts/{accountId}/profile", auditAccountId)
                .header("Authorization", bearer(auditAccessToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(profilePayload)
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.accountId").value(auditAccountId))
            .andExpect(jsonPath("$.data.userType").value("KUSBF"))

        mockMvc.perform(
            delete("/api/admin/signup-audits/{accountId}", auditAccountId)
                .header("Authorization", bearer(developer))
        )
            .andExpect(status().isOk)

        assertThat(accountRepository.findById(auditAccountId)).isEmpty
        assertThat(accountProfileRepository.findById(auditAccountId)).isEmpty
        assertThat(verifiedPhoneIdentityRepository.findByAccountId(auditAccountId)).isEmpty
    }

    @Test
    fun reservationRequestLifecyclePersistsThroughControllerServiceAndMySql() {
        val account = accountRepository.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val waitingAccount = accountRepository.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val crew = crewRepository.saveAndFlush(
            CoreCrew(teachingEnabled = true,
                name = "Api Snow Club",
                status = CrewStatus.ACTIVE,
                dailyCapacity = 1,
                capacityLimited = true,
                reservationPeriodLimitDays = 7,
                crewPin = "1234",
                crewPinHash = "hash"
            )
        )
        crewMembershipRepository.saveAndFlush(
            CrewMembership(
                account = account,
                crew = crew,
                role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE,
                joinedAt = LocalDateTime.now()
            )
        )
        crewMembershipRepository.saveAndFlush(
            CrewMembership(
                account = waitingAccount,
                crew = crew,
                role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE,
                joinedAt = LocalDateTime.now()
            )
        )

        val reservationDate = LocalDate.now().plusDays(7)
        val payload = objectMapper.writeValueAsString(
            mapOf("stayPolicyVersion" to 1, "dates" to listOf(reservationDate.toString()))
        )

        val firstResponse = mockMvc.perform(
            post("/api/crews/{crewId}/reservations", crew.id)
                .header("Authorization", bearer(account))
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload)
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.results[0].success").value(true))
            .andExpect(jsonPath("$.data.results[0].status").value("CONFIRMED"))
            .andExpect(jsonPath("$.data.results[0].reservationCode").value(Matchers.matchesPattern("RS-[0-9A-HJKMNP-TV-Z]{8}")))
            .andReturn()
            .response
            .contentAsString
        val confirmedReservationId = objectMapper.readTree(firstResponse)
            .path("data")
            .path("results")
            .path(0)
            .path("reservationId")
            .asLong()

        mockMvc.perform(
            get("/api/crews/{crewId}", crew.id)
                .header("Authorization", bearer(account))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.crewId").value(crew.id))
            .andExpect(jsonPath("$.data.crewCode").value(crew.publicCode))
            .andExpect(jsonPath("$.data.role").value("CREW_MEMBER"))

        mockMvc.perform(
            post("/api/crews/{crewId}/reservations/{reservationId}/teaching", crew.id, confirmedReservationId)
                .header("Authorization", bearer(account))
        )
            .andExpect(status().isOk)

        mockMvc.perform(
            get("/api/crews/{crewId}/calendar/my", crew.id)
                .queryParam("date", reservationDate.toString())
                .header("Authorization", bearer(account))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.my_reservations[0].reservation_id").value(confirmedReservationId))
            .andExpect(jsonPath("$.data.my_reservations[0].teaching").value(true))

        mockMvc.perform(
            get("/api/users/me/reservations")
                .header("Authorization", bearer(account))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].reservation_id").value(confirmedReservationId))
            .andExpect(jsonPath("$.data[0].teaching").value(true))

        mockMvc.perform(
            post("/api/crews/{crewId}/reservations", crew.id)
                .header("Authorization", bearer(waitingAccount))
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload)
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.results[0].success").value(true))
            .andExpect(jsonPath("$.data.results[0].status").value("WAITING"))
            .andExpect(jsonPath("$.data.results[0].waitlistPosition").value(1))

        mockMvc.perform(
            get("/api/crews/{crewId}/reservations/days/{reservationDate}", crew.id, reservationDate)
                .header("Authorization", bearer(account))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.confirmedCount").value(1))
            .andExpect(jsonPath("$.data.waitingCount").value(1))

        mockMvc.perform(
            delete("/api/crews/{crewId}/reservations/{reservationId}", crew.id, confirmedReservationId)
                .header("Authorization", bearer(account))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("CANCELED"))

        mockMvc.perform(
            get("/api/crews/{crewId}/reservations/days/{reservationDate}", crew.id, reservationDate)
                .header("Authorization", bearer(waitingAccount))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.confirmedCount").value(1))
            .andExpect(jsonPath("$.data.waitingCount").value(0))

        val reservationDay: ReservationDay = reservationDayRepository.findBySeasonHouseAndReservationDate(crew.requireActiveSeasonHouse(), reservationDate)
            .orElseThrow()
        assertThat(reservationDay.bookings.count { it.status == ReservationStatus.CONFIRMED })
            .isEqualTo(1)
    }

    @Test
    fun schoolCatalogSearchesAliasesAndReturnsDomainsAndStableCode() {
        val account = accountRepository.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val school = schoolRepository.saveAndFlush(
            School(name = "Korea Advanced Institute of Science and Technology")
        )
        schoolAliasRepository.saveAndFlush(
            SchoolAlias(
                school = school,
                alias = "KAIST",
                normalizedAlias = "kaist"
            )
        )
        schoolEmailDomainRepository.saveAndFlush(
            SchoolEmailDomain(
                school = school,
                domain = "kaist.ac.kr"
            )
        )

        mockMvc.perform(
            get("/api/schools")
                .queryParam("query", "KAIST")
                .header("Authorization", bearer(account))
        )
            .andExpect(status().isOk)
            .andExpect(
                jsonPath(
                    "$.data[?(@.schoolCode == '" + school.publicCode + "')].name"
                ).value(Matchers.hasItem(school.name))
            )
            .andExpect(
                jsonPath(
                    "$.data[?(@.schoolCode == '" + school.publicCode + "')].aliases[0]"
                ).value(Matchers.hasItem("KAIST"))
            )
            .andExpect(
                jsonPath(
                    "$.data[?(@.schoolCode == '" + school.publicCode + "')].emailDomains[0]"
                ).value(Matchers.hasItem("kaist.ac.kr"))
            )

        assertThat(school.publicCode).matches("SC-[0-9A-HJKMNP-TV-Z]{8}")
    }

    private fun bearer(account: Account): String {
        return bearer(jwtService.generateAccessToken(account.id))
    }

    private fun bearer(token: String): String {
        return "Bearer $token"
    }

    companion object {
        private val mysql = IntegrationMySql("foundation_api")

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) {
            registry.add("METRICS_SCRAPE_TOKEN") { "integration-test-metrics-token" }
            registry.add("boardbuddy.build.revision") { "integration-test-revision" }
            registry.add("boardbuddy.web.allowed-origins") { "https://stg.boardbuddy.kr" }
            mysql.register(registry)
        }
    }
}
