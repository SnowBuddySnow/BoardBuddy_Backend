package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.crew.domain.LateApplicationApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Read-side availability shared by member and guest calendars. A post-deadline date is shown as
 * bookable only while a house-wide seat remains; the write path rechecks under the day lock.
 */
@Component
class SeasonBookingAvailability(
    private val bookings: ReservationBookingRepository,
    private val flags: FeatureFlags
) {
    data class Day(
        val date: LocalDate,
        val bookable: Boolean,
        val opensAt: LocalDateTime?,
        val unavailableReason: String?,
        /** REGULAR, LATE_AUTO or LATE_REVIEW when bookable. */
        val bookingMode: String?
    )

    fun lateApplicationActive(house: SeasonHouse): Boolean =
        house.lateApplicationEnabled && flags.isEnabled(ReleaseFlags.SEASON_LATE_APPLICATION)

    /** [guestReview] is null for members, otherwise whether the guest's crew reviews guest bookings. */
    fun range(house: SeasonHouse, from: LocalDate, to: LocalDate, now: LocalDateTime, guestReview: Boolean? = null): List<Day> {
        val late = lateApplicationActive(house)
        val confirmed by lazy {
            bookings.countCalendarBookingsBySeasonHouse(house.id!!, from, to.plusDays(1), ReservationStatus.CONFIRMED)
                .associate { it.reservationDate to it.confirmedCount }
        }
        val guests by lazy {
            if (guestReview == null || house.guestDailyCapacity == null) emptyMap()
            else bookings.countConfirmedGuestsBySeasonHouse(house.id!!, from, to.plusDays(1))
                .associate { it.reservationDate to it.confirmedCount }
        }
        return generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { date ->
            decide(house, date, now, late, guestReview, { confirmed[date] ?: 0L }, { guests[date] ?: 0L })
        }.toList()
    }

    fun day(house: SeasonHouse, date: LocalDate, now: LocalDateTime, confirmedCount: Long, confirmedGuestCount: Long, guestReview: Boolean? = null): Day =
        decide(house, date, now, lateApplicationActive(house), guestReview, { confirmedCount }, { confirmedGuestCount })

    private fun decide(
        house: SeasonHouse,
        date: LocalDate,
        now: LocalDateTime,
        late: Boolean,
        guestReview: Boolean?,
        confirmed: () -> Long,
        confirmedGuests: () -> Long
    ): Day {
        val decision = ReservationSchedule.booking(house, date, now, late)
        if (decision.phase == ReservationSchedule.BookingPhase.REGULAR) return Day(date, true, null, null, "REGULAR")
        if (decision.phase != ReservationSchedule.BookingPhase.LATE) return Day(date, false, decision.opensAt, decision.reason, null)
        val houseSeat = !house.capacityLimited || confirmed() < house.dailyCapacity
        val guestSeat = guestReview == null || house.guestDailyCapacity == null || confirmedGuests() < house.guestDailyCapacity!!
        if (!houseSeat || !guestSeat) return Day(date, false, null, "LATE_CAPACITY_FULL", null)
        val review = house.lateApplicationApprovalMode == LateApplicationApprovalMode.MANAGER_APPROVAL || guestReview == true
        return Day(date, true, null, null, if (review) "LATE_REVIEW" else "LATE_AUTO")
    }
}
