package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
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
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.LocalDateTime

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(
    properties = [
        "spring.datasource.url=jdbc:h2:mem:reservation_guest_api_mockmvc_test;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"
    ]
)
class ReservationAndGuestApiMockMvcTest {

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var objectMapper: ObjectMapper
    @Autowired private lateinit var jwtService: FoundationJwtService
    @Autowired private lateinit var accountRepository: AccountRepository
    @Autowired private lateinit var profileRepository: AccountProfileRepository
    @Autowired private lateinit var crewRepository: CoreCrewRepository
    @Autowired private lateinit var membershipRepository: CrewMembershipRepository
    @Autowired private lateinit var reservationDayRepository: ReservationDayRepository
    @Autowired private lateinit var bookingRepository: ReservationBookingRepository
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

    private fun createAccount(name: String): Account {
        val account = accountRepository.save(Account(status = AccountStatus.ACTIVE))
        profileRepository.save(AccountProfile(account = account, displayName = name, gender = ProfileGender.MALE))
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
        val memberOne = createAccount("Member One")
        val memberTwo = createAccount("Member Two")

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
        membershipRepository.save(
            CrewMembership(
                crew = crew, account = memberOne, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = joinedAt
            )
        )
        membershipRepository.save(
            CrewMembership(
                crew = crew, account = memberTwo, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = joinedAt
            )
        )

        val targetDate = LocalDate.now().plusDays(5)
        reservationDayRepository.save(ReservationDay(crew = crew, reservationDate = targetDate))

        val bookingOneResult = mockMvc.perform(
            post("/api/crews/${crew.id}/reservations")
                .header("Authorization", bearer(memberOne))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"dates":["$targetDate"],"stayPolicyVersion":1}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.results[0].status").value("CONFIRMED"))
            .andReturn()
        val bookingOneId = objectMapper.readTree(bookingOneResult.response.contentAsString)
            .path("data").path("results").get(0).path("reservationId").asLong()

        val bookingTwoResult = mockMvc.perform(
            post("/api/crews/${crew.id}/reservations")
                .header("Authorization", bearer(memberTwo))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"dates":["$targetDate"],"stayPolicyVersion":1}""")
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.results[0].status").value("WAITING"))
            .andExpect(jsonPath("$.data.results[0].waitlistPosition").value(1))
            .andReturn()
        val bookingTwoId = objectMapper.readTree(bookingTwoResult.response.contentAsString)
            .path("data").path("results").get(0).path("reservationId").asLong()

        mockMvc.perform(
            post("/api/crews/${crew.id}/reservations/$bookingOneId/teaching")
                .header("Authorization", bearer(memberOne))
        ).andExpect(status().isOk)
        mockMvc.perform(
            delete("/api/crews/${crew.id}/reservations/$bookingOneId/teaching")
                .header("Authorization", bearer(memberOne))
        ).andExpect(status().isOk)

        val memberMemoBody = """{"paymentStatus":null,"managerMemo":"Confirmed check-in note"}"""
        mockMvc.perform(
            patch("/api/crews/${crew.id}/reservations/$bookingOneId/management")
                .header("Authorization", bearer(memberOne))
                .contentType(MediaType.APPLICATION_JSON)
                .content(memberMemoBody)
        ).andExpect(status().isBadRequest)

        // 1.3: Regular crew members can also record per-reservation actual usage fee (실제 이용금)
        mockMvc.perform(
            patch("/api/crews/${crew.id}/reservations/$bookingOneId/management")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"paymentStatus":"PAID","managerMemo":"Actual usage fee paid"}""")
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.paymentStatus").value("PAID"))

        mockMvc.perform(
            patch("/api/crews/${crew.id}/reservations/$bookingOneId/management")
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
                .header("Authorization", bearer(memberOne))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].confirmedCount").value(1))
            .andExpect(jsonPath("$.data[0].waitingCount").value(1))

        mockMvc.perform(
            delete("/api/crews/${crew.id}/reservations/$bookingOneId")
                .header("Authorization", bearer(memberOne))
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.status").value("CANCELED"))

        val promoted = bookingRepository.findById(bookingTwoId).orElseThrow()
        assertThat(promoted.status).isEqualTo(ReservationStatus.CONFIRMED)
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
            patch("/api/crews/${crew.id}/info")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"seasonHouseGuestEnabled":false}""")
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
            patch("/api/crews/${crew.id}/info")
                .header("Authorization", bearer(captain))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"seasonHouseGuestEnabled":true}""")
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
}
