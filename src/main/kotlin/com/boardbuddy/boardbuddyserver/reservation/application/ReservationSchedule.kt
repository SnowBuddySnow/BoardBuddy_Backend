package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHousePolicy
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

/** One calculation for previews, availability and booking writes. End dates are inclusive. */
object ReservationSchedule {
    data class Window(val opensAt: LocalDateTime?, val startsOn: LocalDate, val endsOn: LocalDate?) {
        fun contains(date: LocalDate) = date >= startsOn && (endsOn == null || date <= endsOn)
    }

    fun window(policy: SeasonHousePolicy, now: LocalDateTime): Window {
        val day = policy.openDayOfWeek
        val time = policy.openTimeKst
        if (day == null || time == null) return cycle(policy, null, now.toLocalDate())
        var open = previous(day, now).atTime(time)
        if (open > now) open = open.minusWeeks(1)
        return cycle(policy, open, open.toLocalDate().plusDays(policy.openOffsetDays.toLong()))
    }

    fun next(policy: SeasonHousePolicy, now: LocalDateTime): Window? {
        val day = policy.openDayOfWeek ?: return null
        val time = policy.openTimeKst ?: return null
        var open = previous(day, now).atTime(time)
        if (open <= now) open = open.plusWeeks(1)
        return cycle(policy, open, open.toLocalDate().plusDays(policy.openOffsetDays.toLong()))
    }

    fun availability(policy: SeasonHousePolicy, date: LocalDate, now: LocalDateTime): Triple<Boolean, LocalDateTime?, String?> {
        if (!policy.active) return Triple(false, null, "CREW_CLOSED")
        if (date < now.toLocalDate()) return Triple(false, null, "PAST_DATE")
        if (window(policy, now).contains(date)) return Triple(true, null, null)
        val day = policy.openDayOfWeek
        val time = policy.openTimeKst
        if (day == null || time == null) {
            // With an N-date rolling window, the target enters at midnight N-1 days before it.
            val enters = date.minusDays((policy.effectiveBookingWindowDays() - 1).coerceAtLeast(0).toLong()).atStartOfDay()
            return Triple(false, enters.takeIf { it > now }, "NOT_OPEN_YET")
        }
        val span = (policy.effectiveBookingWindowDays() - 1).coerceAtLeast(0).toLong()
        val earliestOpen = date.minusDays(policy.openOffsetDays.toLong() + span)
        var candidate = earliestOpen.with(java.time.temporal.TemporalAdjusters.nextOrSame(day)).atTime(time)
        if (candidate <= now) candidate = next(policy, now)!!.opensAt!!
        val range = cycle(policy, candidate, candidate.toLocalDate().plusDays(policy.openOffsetDays.toLong()))
        return if (range.contains(date)) Triple(false, candidate, "NOT_OPEN_YET") else Triple(false, null, "OUTSIDE_WINDOW")
    }

    private fun cycle(policy: SeasonHousePolicy, open: LocalDateTime?, start: LocalDate) = Window(
        open, start, if (policy.effectiveBookingWindowDays() <= 0) null else start.plusDays(policy.effectiveBookingWindowDays().toLong() - 1)
    )

    private fun previous(day: DayOfWeek, now: LocalDateTime): LocalDate =
        now.toLocalDate().minusDays(Math.floorMod(now.dayOfWeek.value - day.value, 7).toLong())
}
