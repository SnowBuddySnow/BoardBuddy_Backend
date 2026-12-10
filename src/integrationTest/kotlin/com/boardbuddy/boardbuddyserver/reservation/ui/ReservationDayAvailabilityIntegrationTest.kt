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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.time.*

/**
 * The per-night booking state of a whole range comes from the same rule as the single-night response,
 * so a screen never has to re-derive it from the crew's legacy opening fields.
 */
@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
class ReservationDayAvailabilityIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("day_availability")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var mapper: ObjectMapper
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var members: CrewMembershipRepository
    @MockitoBean lateinit var clock: Clock
    private lateinit var crew: CoreCrew
    private lateinit var manager: Account
    private lateinit var member: Account
    private lateinit var outsider: Account
    private fun bearer(a: Account) = "Bearer ${jwt.generateAccessToken(a.id)}"

    @BeforeEach fun setup() {
        whenever(clock.zone).thenReturn(ZoneId.of("Asia/Seoul"))
        // Thursday 2026-12-10, 23:00 KST
        whenever(clock.instant()).thenReturn(Instant.parse("2026-12-10T14:00:00Z"))
        crew = crews.saveAndFlush(CoreCrew(name = "Availability ${System.nanoTime()}", status = CrewStatus.ACTIVE,
            crewPin = "1234", crewPinHash = "test", reservationPeriodLimitDays = 0))
        manager = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        member = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        outsider = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        for ((account, role) in listOf(manager to CrewRole.CREW_CAPTAIN, member to CrewRole.CREW_MEMBER)) {
            members.saveAndFlush(CrewMembership(account = account, crew = crew, role = role,
                managerAccess = role == CrewRole.CREW_CAPTAIN, status = CrewMembershipStatus.ACTIVE,
                joinedAt = LocalDateTime.of(2026, 11, 1, 0, 0)))
        }
    }

    private fun policy(body: String) = mvc.perform(put("/api/crews/${crew.id}/season-house/policy")
        .header("Authorization", bearer(manager)).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk)
    private fun range(from: String, to: String, who: Account = member) = mvc.perform(
        get("/api/crews/${crew.id}/reservations/days/availability").param("from", from).param("to", to)
            .header("Authorization", bearer(who)))

    @Test fun anAlwaysOpenHouseReportsEveryNightInItsWindowAsBookableAndTheRestWithAReason() {
        // Version 2 counts exactly 7 nights (an older always-open house counts one more).
        policy("""{"alwaysOpen":true,"bookingWindowDays":7,"windowCountVersion":2}""")
        // The crew's own weekly opening fields are unset, which used to read as "Saturday 00:00".
        range("2026-12-09", "2026-12-20")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.length()").value(12))
            .andExpect(jsonPath("$.data[0].date").value("2026-12-09"))
            .andExpect(jsonPath("$.data[0].bookable").value(false))
            .andExpect(jsonPath("$.data[0].unavailableReason").value("PAST_DATE"))
            // Today (Thursday) through the next six nights are inside the 7-night window.
            .andExpect(jsonPath("$.data[1].date").value("2026-12-10"))
            .andExpect(jsonPath("$.data[1].bookable").value(true))
            .andExpect(jsonPath("$.data[1].unavailableReason").doesNotExist())
            .andExpect(jsonPath("$.data[7].date").value("2026-12-16"))
            .andExpect(jsonPath("$.data[7].bookable").value(true))
            // The 17th enters at the next midnight.
            .andExpect(jsonPath("$.data[8].date").value("2026-12-17"))
            .andExpect(jsonPath("$.data[8].bookable").value(false))
            .andExpect(jsonPath("$.data[8].unavailableReason").value("NOT_OPEN_YET"))
            .andExpect(jsonPath("$.data[8].opensAt").value("2026-12-11T00:00:00"))
    }

    @Test fun everyNightMatchesTheSingleNightResponse() {
        policy("""{"openDayOfWeek":"SUNDAY","openTimeKst":"20:00","openOffsetDays":8,"bookingWindowDays":7,"windowCountVersion":2}""")
        val from = LocalDate.of(2026, 12, 9)
        val result = range(from.toString(), from.plusDays(20).toString()).andExpect(status().isOk).andReturn()
        val days = mapper.readTree(result.response.contentAsString).path("data")
        org.junit.jupiter.api.Assertions.assertEquals(21, days.size())
        for (day in days) {
            val single = mvc.perform(get("/api/crews/${crew.id}/reservations/days/${day.path("date").asText()}")
                .header("Authorization", bearer(member))).andExpect(status().isOk).andReturn()
            val expected = mapper.readTree(single.response.contentAsString).path("data")
            for (field in listOf("bookable", "opensAt", "unavailableReason")) {
                org.junit.jupiter.api.Assertions.assertEquals(expected.path(field), day.path(field), "${day.path("date").asText()} $field")
            }
        }
    }

    @Test fun rejectsAnInvertedOrOversizedRangeAndNonMembers() {
        range("2026-12-20", "2026-12-10").andExpect(status().isBadRequest)
        range("2026-10-01", "2027-03-31").andExpect(status().isBadRequest)
        range("2026-12-01", "2026-12-31").andExpect(status().isOk).andExpect(jsonPath("$.data.length()").value(31))
        range("2026-12-01", "2026-12-31", outsider).andExpect { r ->
            org.junit.jupiter.api.Assertions.assertTrue(r.response.status in setOf(400, 403, 409), "unexpected ${r.response.status}")
        }
    }

    @Test fun readingAvailabilityDoesNotCreateReservationDays() {
        policy("""{"alwaysOpen":true,"bookingWindowDays":7}""")
        range("2026-12-10", "2026-12-16").andExpect(status().isOk)
        mvc.perform(get("/api/crews/${crew.id}/reservations/days").param("from", "2026-12-10").param("to", "2026-12-16")
            .header("Authorization", bearer(member))).andExpect(status().isOk).andExpect(jsonPath("$.data.length()").value(0))
    }
}
