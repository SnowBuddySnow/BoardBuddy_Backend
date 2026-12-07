package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.text.Collator
import java.time.Clock
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale

@Service
class SeasonUsageService(
    private val access: SeasonPassService,
    private val days: ReservationDayRepository,
    private val seasonHouseService: SeasonHouseService,
    private val memberships: CrewMembershipRepository,
    private val profiles: AccountProfileRepository,
    private val clock: Clock
) {
    @Transactional(readOnly = true)
    fun summary(managerId: Long, crewId: Long, from: LocalDate, to: LocalDate, sort: String = "name"): Summary {
        access.requireManager(managerId, crewId)
        require(ChronoUnit.DAYS.between(from, to) in 0..365) { "조회 기간은 1~366일이어야 합니다." }
        require(sort in setOf("name", "completed")) { "지원하지 않는 정렬입니다." }
        val house = seasonHouseService.requireActiveLinkForCrew(crewId).seasonHouse
        val bookings = days.findBySeasonHouseAndReservationDateBetweenOrderByReservationDateAsc(house, from, to)
            .flatMap { it.bookings }.filter { it.isActive() && it.bookingCrew.id == crewId }
        val active = memberships.findAllByCrewIdAndStatus(crewId, CrewMembershipStatus.ACTIVE)
        val ids = (active.map { it.account.id!! } + bookings.mapNotNull { it.participantAccount?.id }).toSet()
        val names = if (ids.isEmpty()) emptyMap() else profiles.findByAccountIdIn(ids).associate { it.accountId to it.displayName }
        val today = ZonedDateTime.now(clock).withZoneSameInstant(ReservationBookingService.KST).toLocalDate()
        val collator = Collator.getInstance(Locale.KOREAN)
        val members = ids.map { id ->
            row("MEMBER", id, names[id] ?: "회원 #$id", bookings.filter { it.participantAccount?.id == id }, today)
        }
        val guests = bookings.filter { it.guest != null }.groupBy { it.guest!!.id!! }.map { (id, items) ->
            row("GUEST", id, items.first().guest!!.name, items, today)
        }
        val comparator = Comparator<Row> { a, b ->
            val count = if (sort == "completed") b.completedNights.compareTo(a.completedNights) else 0
            if (count != 0) count else collator.compare(a.name, b.name)
        }
        return Summary(from, to, members.sortedWith(comparator), guests.sortedWith(comparator))
    }

    private fun row(kind: String, id: Long, name: String, bookings: List<ReservationBooking>, today: LocalDate) = Row(
        kind, id, name,
        bookings.count { it.isStayCompleted(today) },
        bookings.count { it.status == ReservationStatus.CONFIRMED && !it.isStayCompleted(today) && it.reservationDay.reservationDate >= today },
        // Past confirmed stays complete automatically; only completions recorded before that rule could differ.
        bookings.count { it.status == ReservationStatus.CONFIRMED && !it.isStayCompleted(today) && it.reservationDay.reservationDate < today },
        bookings.count { it.status == ReservationStatus.WAITING },
        bookings.count { it.status == ReservationStatus.PENDING_APPROVAL }
    )

    data class Row(val kind: String, val id: Long, val name: String, val completedNights: Int,
        val upcomingNights: Int, val uncompletedPastNights: Int, val waitingNights: Int, val pendingNights: Int)
    data class Summary(val from: LocalDate, val to: LocalDate, val members: List<Row>, val guests: List<Row>)
}
