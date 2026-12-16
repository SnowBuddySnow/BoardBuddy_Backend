package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.crew.domain.CancelCutoffMode
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/** One calculation for previews, availability and booking writes. End dates are inclusive. */
object ReservationSchedule {
    data class Window(val opensAt: LocalDateTime?, val startsOn: LocalDate, val endsOn: LocalDate?) {
        fun contains(date: LocalDate) = date >= startsOn && (endsOn == null || date <= endsOn)
    }

    fun window(house: SeasonHouse, now: LocalDateTime): Window {
        val day = house.openDayOfWeek
        val time = house.openTimeKst
        if (day == null || time == null) return cycle(house, null, now.toLocalDate())
        var open = previous(day, now).atTime(time)
        if (open > now) open = open.minusWeeks(1)
        return cycle(house, open, open.toLocalDate().plusDays(house.openOffsetDays.toLong()))
    }

    fun next(house: SeasonHouse, now: LocalDateTime): Window? {
        val day = house.openDayOfWeek ?: return null
        val time = house.openTimeKst ?: return null
        var open = previous(day, now).atTime(time)
        if (open <= now) open = open.plusWeeks(1)
        return cycle(house, open, open.toLocalDate().plusDays(house.openOffsetDays.toLong()))
    }

    fun availability(house: SeasonHouse, date: LocalDate, now: LocalDateTime): Triple<Boolean, LocalDateTime?, String?> {
        if (!house.active) return Triple(false, null, "CREW_CLOSED")
        if (date < now.toLocalDate()) return Triple(false, null, "PAST_DATE")
        if (house.cancelCutoffMode == CancelCutoffMode.BOOKING_PERIOD &&
            !now.isBefore(house.cancelCutoffDateTimeKst(date))) return Triple(false, null, "BOOKING_CLOSED")
        if (window(house, now).contains(date)) return Triple(true, null, null)
        val day = house.openDayOfWeek
        val time = house.openTimeKst
        if (day == null || time == null) {
            // With an N-date rolling window, the target enters at midnight N-1 days before it.
            val enters = date.minusDays((house.effectiveBookingWindowDays() - 1).coerceAtLeast(0).toLong()).atStartOfDay()
            return Triple(false, enters.takeIf { it > now }, "NOT_OPEN_YET")
        }
        val span = (house.effectiveBookingWindowDays() - 1).coerceAtLeast(0).toLong()
        val earliestOpen = date.minusDays(house.openOffsetDays.toLong() + span)
        var candidate = earliestOpen.with(java.time.temporal.TemporalAdjusters.nextOrSame(day)).atTime(time)
        if (candidate <= now) candidate = next(house, now)!!.opensAt!!
        val range = cycle(house, candidate, candidate.toLocalDate().plusDays(house.openOffsetDays.toLong()))
        return if (range.contains(date)) Triple(false, candidate, "NOT_OPEN_YET") else Triple(false, null, "OUTSIDE_WINDOW")
    }

    enum class BookingPhase { REGULAR, LATE }

    /** Result of [booking]: [phase] is set only when [bookable]. */
    data class BookingDecision(
        val bookable: Boolean,
        val phase: BookingPhase?,
        val opensAt: LocalDateTime?,
        val reason: String?
    )

    /**
     * Booking availability including post-deadline applications for remaining seats.
     * [lateApplicationActive] is the house setting combined with its release flag. Seats are
     * checked by the caller under the day lock; this only decides the schedule.
     * Cancellation never uses this: see [cancellationAllowed].
     */
    fun booking(house: SeasonHouse, date: LocalDate, now: LocalDateTime, lateApplicationActive: Boolean): BookingDecision {
        val (bookable, opensAt, reason) = availability(house, date, now)
        if (bookable) return BookingDecision(true, BookingPhase.REGULAR, null, null)
        val regular = BookingDecision(false, null, opensAt, reason ?: "OUTSIDE_WINDOW")
        if (!lateApplicationActive || reason == "CREW_CLOSED" || reason == "PAST_DATE") return regular
        if (!deadlinePassed(house, date, now) || !hasOpened(house, date, now)) return regular
        if (house.lateApplicationSameDayBlocked && date == now.toLocalDate()) {
            return BookingDecision(false, null, null, "SAME_DAY_BOOKING_CLOSED")
        }
        return BookingDecision(true, BookingPhase.LATE, null, null)
    }

    /** The regular booking period for [date] has ended before the stay. */
    private fun deadlinePassed(house: SeasonHouse, date: LocalDate, now: LocalDateTime): Boolean {
        if (house.cancelCutoffMode == CancelCutoffMode.BOOKING_PERIOD &&
            !now.isBefore(house.cancelCutoffDateTimeKst(date))) return true
        // A weekly schedule has moved on to a later stay week.
        return house.openDayOfWeek != null && house.openTimeKst != null && date < window(house, now).startsOn
    }

    /** [date] belonged to a booking cycle that has already opened, so it was offered once. */
    private fun hasOpened(house: SeasonHouse, date: LocalDate, now: LocalDateTime): Boolean {
        val days = house.effectiveBookingWindowDays()
        if (days <= 0) return true // An unlimited window offers every date once it first opens.
        val day = house.openDayOfWeek
        val time = house.openTimeKst
        if (day == null || time == null) {
            return !date.minusDays((days - 1).toLong()).isAfter(now.toLocalDate())
        }
        val span = (days - 1).coerceAtLeast(0).toLong()
        val offset = house.openOffsetDays.toLong()
        var open = date.minusDays(offset + span).with(java.time.temporal.TemporalAdjusters.nextOrSame(day)).atTime(time)
        while (!open.toLocalDate().plusDays(offset).isAfter(date)) {
            if (open > now) return false
            if (cycle(house, open, open.toLocalDate().plusDays(offset)).contains(date)) return true
            open = open.plusWeeks(1)
        }
        return false
    }

    /** In BOOKING_PERIOD mode, opening, closing and date bounds are shared by both actions. */
    fun cancellationAllowed(house: SeasonHouse, date: LocalDate, now: LocalDateTime): Boolean =
        if (house.cancelCutoffMode == CancelCutoffMode.BOOKING_PERIOD) availability(house, date, now).first
        else now.isBefore(house.cancelCutoffDateTimeKst(date))

    private fun cycle(house: SeasonHouse, open: LocalDateTime?, start: LocalDate) = Window(
        open, start, if (house.effectiveBookingWindowDays() <= 0) null else start.plusDays(house.effectiveBookingWindowDays().toLong() - 1)
    )

    private fun previous(day: DayOfWeek, now: LocalDateTime): LocalDate =
        now.toLocalDate().minusDays(Math.floorMod(now.dayOfWeek.value - day.value, 7).toLong())
}
