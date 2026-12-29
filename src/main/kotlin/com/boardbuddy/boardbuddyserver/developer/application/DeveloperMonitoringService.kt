package com.boardbuddy.boardbuddyserver.developer.application

import com.boardbuddy.boardbuddyserver.developer.domain.DeveloperScope
import com.boardbuddy.boardbuddyserver.developer.infrastructure.DeveloperAgentGrantRepository
import com.boardbuddy.boardbuddyserver.developer.infrastructure.DeveloperMonitoringStore
import com.boardbuddy.boardbuddyserver.developer.infrastructure.DeveloperMonitoringStore.*
import org.springframework.security.core.Authentication
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

@Service
class DeveloperMonitoringService(
    private val access: DeveloperAccessService,
    private val store: DeveloperMonitoringStore,
    private val grants: DeveloperAgentGrantRepository,
    private val clock: Clock
) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun dailySummary(auth: Authentication, hours: Int): DailySummary {
        val actor = access.authorize(auth, DeveloperScope.MONITOR_READ)
        require(hours in 1..168) { "Hours must be between 1 and 168" }
        val now = LocalDateTime.now(clock)
        val since = now.minusHours(hours.toLong())
        val today = now.toLocalDate()
        val days = store.upcomingDays(today).groupBy { it.houseId }
        val bookings = store.upcomingBookingsByCrew(today, since).groupBy { it.houseId }
        val crews = store.crews(since)
        val summary = DailySummary(
            generatedAt = now,
            since = since,
            grantExpiresAt = actor.grantId?.let { grants.findById(it).orElseThrow().expiresAt },
            reservations = store.reservationChanges(since),
            seasonHouses = store.activeHouses().map { house ->
                HouseSummary(house.id, house.name, house.dailyCapacity, house.capacityLimited, house.settings, house.version,
                    house.updatedByAccountId, house.updatedAt, !house.updatedAt.isBefore(since),
                    bookings[house.id].orEmpty().map(CrewBooking::from),
                    days[house.id].orEmpty().map { DaySummary.from(it, house) })
            },
            totalMembers = crews.sumOf { it.members },
            crews = crews,
            crewsAwaitingApproval = store.crewsAwaitingApproval(),
            developerChanges = store.developerChanges(since),
            managerActions = store.managerActions(since)
        )
        access.audit(actor, "DAILY_SUMMARY_READ", "MONITORING", "daily-summary", "Read operation", null, null)
        return summary
    }

    data class DailySummary(val generatedAt: LocalDateTime, val since: LocalDateTime, val grantExpiresAt: LocalDateTime?,
        val reservations: ReservationChanges, val seasonHouses: List<HouseSummary>, val totalMembers: Int,
        val crews: List<CrewStatusRow>, val crewsAwaitingApproval: List<PendingCrewRow>,
        val developerChanges: List<DeveloperChangeRow>, val managerActions: List<ManagerActionRow>)
    data class HouseSummary(val id: Long, val name: String, val dailyCapacity: Int, val capacityLimited: Boolean,
        val settings: HouseSettings, val version: Long, val updatedByAccountId: Long?, val updatedAt: LocalDateTime,
        val changedInWindow: Boolean, val crews: List<CrewBooking>, val days: List<DaySummary>)
    data class CrewBooking(val crewId: Long, val crewName: String, val nights: Int, val people: Int,
        val firstStay: LocalDate, val lastStay: LocalDate, val newNights: Int) {
        companion object { fun from(r: CrewBookingRow) =
            CrewBooking(r.crewId, r.crewName, r.nights, r.people, r.firstStay, r.lastStay, r.newNights) }
    }
    /** [unexplainedOverCapacity] excludes bookings a manager confirmed over the limit on purpose. */
    data class DaySummary(val date: LocalDate, val confirmed: Int, val overridden: Int, val waiting: Int,
        val waitingHouseFull: Int, val overCapacity: Boolean, val unexplainedOverCapacity: Boolean) {
        companion object { fun from(d: DayRow, house: HouseRow) = DaySummary(d.date, d.confirmed, d.overridden, d.waiting,
            d.waitingHouseFull, house.capacityLimited && d.confirmed > house.dailyCapacity,
            house.capacityLimited && d.confirmed - d.overridden > house.dailyCapacity) }
    }
}
