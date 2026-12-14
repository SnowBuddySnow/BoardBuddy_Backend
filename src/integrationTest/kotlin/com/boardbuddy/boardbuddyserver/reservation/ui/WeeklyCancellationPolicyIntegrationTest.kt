package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import tools.jackson.databind.ObjectMapper
import java.time.*

@SpringBootTest(properties = ["boardbuddy.feature-flags.environment=staging", "boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
class WeeklyCancellationPolicyIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("weekly_cancellation")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var mapper: ObjectMapper
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var members: CrewMembershipRepository
    @MockitoBean lateinit var clock: Clock
    @Autowired lateinit var guests: com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository
    private val cutoff = Instant.parse("2026-12-11T11:00:00Z") // Friday 20:00 KST
    private lateinit var crew: CoreCrew
    private lateinit var manager: Account
    private lateinit var member: Account
    private fun bearer(a: Account) = "Bearer ${jwt.generateAccessToken(a.id)}"
    @BeforeEach fun setup() {
        whenever(clock.zone).thenReturn(ZoneId.of("Asia/Seoul"))
        whenever(clock.instant()).thenReturn(cutoff.minusNanos(1))
        crew = crews.saveAndFlush(CoreCrew(name = "Weekly ${System.nanoTime()}", status = CrewStatus.ACTIVE,
            crewPin = "1234", crewPinHash = "test", reservationPeriodLimitDays = 0))
        manager = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        member = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        for ((account, role) in listOf(manager to CrewRole.CREW_CAPTAIN, member to CrewRole.CREW_MEMBER)) {
            members.saveAndFlush(CrewMembership(account = account, crew = crew, role = role,
                managerAccess = role == CrewRole.CREW_CAPTAIN, status = CrewMembershipStatus.ACTIVE,
                joinedAt = LocalDateTime.of(2026, 11, 1, 0, 0)))
        }
    }
    private fun policy(body: String) = mvc.perform(put("/api/crews/${crew.id}/season-house/policy")
        .header("Authorization", bearer(manager)).contentType(MediaType.APPLICATION_JSON).content(body))
    private fun book(date: String): Long {
        val result = mvc.perform(post("/api/crews/${crew.id}/reservations")
            .header("Authorization", bearer(member)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"dates":["$date"],"stayPolicyVersion":1}"""))
            .andExpect(status().isCreated).andExpect(jsonPath("$.data.results[0].success").value(true)).andReturn()
        return mapper.readTree(result.response.contentAsString).path("data").path("results").path(0).path("reservationId").asLong()
    }
    @Test fun weeklyPolicyPersistsPreviewsWithoutWritingAndCanReturnToDailyMode() {
        whenever(clock.instant()).thenReturn(Instant.parse("2026-12-06T10:00:00Z"))
        val weekly = """{"cancelCutoffMode":"PREVIOUS_WEEK","cancelCutoffDayOfWeek":"FRIDAY","cancelCutoffTimeKst":"20:00","openDayOfWeek":"SUNDAY","openTimeKst":"20:00","openOffsetDays":8,"bookingWindowDays":7,"windowCountVersion":2}"""
        mvc.perform(post("/api/crews/${crew.id}/season-house/policy/preview")
            .header("Authorization", bearer(manager)).contentType(MediaType.APPLICATION_JSON).content(weekly))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.next.startsOn").value("2026-12-14"))
            .andExpect(jsonPath("$.data.next.endsOn").value("2026-12-20"))
            .andExpect(jsonPath("$.data.exampleCancelCutoffAt").value("2026-12-11T20:00:00"))
        mvc.perform(get("/api/crews/${crew.id}/season-house/policy").header("Authorization", bearer(manager)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.cancelCutoffMode").value("STAY_DATE"))
        policy(weekly).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.cancelCutoffMode").value("PREVIOUS_WEEK"))
            .andExpect(jsonPath("$.data.cancelCutoffDayOfWeek").value("FRIDAY"))
        policy("""{"dailyCapacity":10}""").andExpect(status().isOk)
            .andExpect(jsonPath("$.data.cancelCutoffMode").value("PREVIOUS_WEEK"))
        mvc.perform(get("/api/crews/${crew.id}/season-house/policy").header("Authorization", bearer(manager)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.cancelCutoffDayOfWeek").value("FRIDAY"))
        // The house-level endpoint shares the same fields and read model.
        val houseId = crew.requireActiveSeasonHouseLink().seasonHouse.id!!
        mvc.perform(put("/api/season-houses/$houseId/policy").header("Authorization", bearer(manager))
            .contentType(MediaType.APPLICATION_JSON).content("""{"cancelCutoffMode":"STAY_DATE","cancelCutoffDayOffset":-3}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.cancelCutoffMode").value("STAY_DATE"))
        policy("""{"cancelCutoffMode":"INVALID"}""").andExpect(status().isBadRequest)
        policy("""{"cancelCutoffDayOfWeek":"FUNDAY"}""").andExpect(status().isBadRequest)
        mvc.perform(put("/api/crews/${crew.id}/season-house/policy").header("Authorization", bearer(member))
            .contentType(MediaType.APPLICATION_JSON).content(weekly)).andExpect(status().isForbidden)
    }
    @Test fun cancellationIsAllowedBeforeCutoffAndBlockedForTheEntireWeekAtTheExactInstant() {
        policy("""{"cancelCutoffMode":"PREVIOUS_WEEK","cancelCutoffDayOfWeek":"FRIDAY","cancelCutoffTimeKst":"20:00","alwaysOpen":true,"bookingWindowDays":0}""")
            .andExpect(status().isOk)
        val before = book("2026-12-14")
        mvc.perform(delete("/api/crews/${crew.id}/reservations/$before").header("Authorization", bearer(member)))
            .andExpect(status().isOk)
        val dates = (14..20).map { "2026-12-$it" }
        val bookings = dates.map { book(it) }
        whenever(clock.instant()).thenReturn(cutoff)
        for (id in bookings) {
            mvc.perform(delete("/api/crews/${crew.id}/reservations/$id").header("Authorization", bearer(member)))
                .andExpect(status().isBadRequest)
        }
        mvc.perform(get("/api/crews/${crew.id}/season-house/matrix").param("from", dates.first()).param("to", dates.last())
            .header("Authorization", bearer(manager))).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.days[*].cancelCutoffAtKst").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.equalTo("2026-12-11T20:00:00"))))
            .andExpect(jsonPath("$.data.days[*].pastCutoff").value(org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.equalTo(true))))
        // Manager exception remains available; the following week's cancellation is still open.
        mvc.perform(delete("/api/crews/${crew.id}/season-house/reservations/${bookings.last()}/override")
            .param("reason", "weekly cutoff exception").header("Authorization", bearer(manager))).andExpect(status().isOk)
        val nextWeek = book("2026-12-21")
        mvc.perform(delete("/api/crews/${crew.id}/reservations/$nextWeek").header("Authorization", bearer(member)))
            .andExpect(status().isOk)
    }
    @Test fun matchingBookingPeriodBlocksMemberAndGuestApplicationsAndCancellationTogether() {
        policy("""{"cancelCutoffMode":"BOOKING_PERIOD","cancelCutoffDayOfWeek":"FRIDAY","cancelCutoffTimeKst":"20:00","openDayOfWeek":"SUNDAY","openTimeKst":"20:00","openOffsetDays":8,"bookingWindowDays":7,"windowCountVersion":2}""")
            .andExpect(status().isOk).andExpect(jsonPath("$.data.cancelCutoffMode").value("BOOKING_PERIOD"))
        val beforeClose = book("2026-12-14")
        mvc.perform(delete("/api/crews/${crew.id}/reservations/$beforeClose").header("Authorization", bearer(member)))
            .andExpect(status().isOk)
        val dates = (14..20).map { "2026-12-$it" }
        val ids = dates.map { book(it) }
        val guest = guests.saveAndFlush(com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest(
            name = "Shared deadline", normalizedPhoneNumber = "+8210${System.nanoTime().toString().takeLast(8)}",
            phoneVerifiedAt = LocalDateTime.of(2026, 12, 1, 0, 0)))
        whenever(clock.instant()).thenReturn(cutoff)
        for ((index, date) in dates.withIndex()) {
            mvc.perform(get("/api/crews/${crew.id}/reservations/days/$date").header("Authorization", bearer(member)))
                .andExpect(status().isOk).andExpect(jsonPath("$.data.bookable").value(false))
                .andExpect(jsonPath("$.data.unavailableReason").value("BOOKING_CLOSED"))
                .andExpect(jsonPath("$.data.cancellable").value(false))
            for (suffix in listOf("", ",\"guestId\":${guest.id}")) {
                val response = mvc.perform(post("/api/crews/${crew.id}/reservations").header("Authorization", bearer(member))
                    .contentType(MediaType.APPLICATION_JSON).content("""{"dates":["$date"],"stayPolicyVersion":1$suffix}"""))
                if (suffix.isNotEmpty()) response.andExpect(status().isForbidden) // Guests must use their own verified invitation.
                else response.andExpect(status().isCreated).andExpect(jsonPath("$.data.results[0].success").value(false))
                    .andExpect(jsonPath("$.data.results[0].message").value("신청·취소 가능 기간이 아닙니다. 오픈 일정과 마감 시각을 확인해 주세요."))
            }
            mvc.perform(delete("/api/crews/${crew.id}/reservations/${ids[index]}").header("Authorization", bearer(member)))
                .andExpect(status().isBadRequest)
        }
        // The next week's opening releases both actions together, without reopening the closed week.
        whenever(clock.instant()).thenReturn(Instant.parse("2026-12-13T11:00:00Z"))
        val nextId = book("2026-12-21")
        mvc.perform(delete("/api/crews/${crew.id}/reservations/$nextId").header("Authorization", bearer(member)))
            .andExpect(status().isOk)
        mvc.perform(delete("/api/crews/${crew.id}/season-house/reservations/${ids.last()}/override")
            .param("reason", "shared deadline exception").header("Authorization", bearer(manager))).andExpect(status().isOk)
        // Changing back to the original mode restores independent booking availability.
        policy("""{"cancelCutoffMode":"STAY_DATE","alwaysOpen":true,"bookingWindowDays":0}""").andExpect(status().isOk)
        book("2026-12-20")
    }
}
