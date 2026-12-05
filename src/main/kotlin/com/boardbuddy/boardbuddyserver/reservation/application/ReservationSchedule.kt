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
