package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.crew.domain.CancelCutoffMode
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.*

class ReservationScheduleTest {
    private fun policy(days: Int = 7) = SeasonHouse(name = "Test House",
        openDayOfWeek = DayOfWeek.WEDNESDAY, openTimeKst = LocalTime.of(20, 0), openOffsetDays = 7,
        bookingWindowDays = days, windowCountVersion = 2)

    @Test fun weeklyOpeningChangesAtTheExactInstantAndCountsInclusiveOvernights() {
        val p = policy()
        val open = LocalDateTime.of(2026, 12, 2, 20, 0)
        val first = LocalDate.of(2026, 12, 9)
        assertThat(ReservationSchedule.availability(p, first, open.minusNanos(1)).first).isFalse()
        assertThat(ReservationSchedule.availability(p, first, open).first).isTrue()
        assertThat(ReservationSchedule.window(p, open).endsOn).isEqualTo(LocalDate.of(2026, 12, 15))
        assertThat(ReservationSchedule.availability(p, first.plusDays(7), open).first).isFalse()
        assertThat(ReservationSchedule.next(p, open)!!.opensAt).isEqualTo(open.plusWeeks(1))
    }

    @Test fun exactAlwaysOpenWindowsHandleOneDateLeapDayAndUnlimited() {
        val now = LocalDateTime.of(2028, 2, 28, 23, 59)
        val p = policy(1).apply { openDayOfWeek = null; openTimeKst = null }
        assertThat(ReservationSchedule.window(p, now).endsOn).isEqualTo(now.toLocalDate())
        assertThat(ReservationSchedule.availability(p, now.toLocalDate().plusDays(1), now).second).isEqualTo(now.toLocalDate().plusDays(1).atStartOfDay())
        p.bookingWindowDays = 2
        assertThat(ReservationSchedule.window(p, now).endsOn).isEqualTo(LocalDate.of(2028, 2, 29))
        p.bookingWindowDays = 0
        assertThat(ReservationSchedule.window(p, now).endsOn).isNull()
        assertThat(ReservationSchedule.availability(p, LocalDate.of(2030, 1, 1), now).first).isTrue()
    }

    @Test fun persistedLegacyAlwaysOpenBoundsDoNotShiftUntilExplicitConversion() {
        val p = policy(7).apply { openDayOfWeek = null; openTimeKst = null; windowCountVersion = 1 }
        val now = LocalDateTime.of(2026, 12, 31, 0, 0)
        val old = ReservationSchedule.window(p, now)
        assertThat(old.endsOn).isEqualTo(LocalDate.of(2027, 1, 7))
        p.bookingWindowDays = p.effectiveBookingWindowDays(); p.windowCountVersion = 2
        assertThat(ReservationSchedule.window(p, now)).isEqualTo(old)
    }

    @Test fun finiteGapsAndOverlapsKeepRollingCycleSemantics() {
        val now = LocalDateTime.of(2026, 12, 2, 20, 0)
        for (days in listOf(1, 6, 7, 8)) {
            val p = policy(days)
            val window = ReservationSchedule.window(p, now)
            assertThat(window.endsOn).isEqualTo(window.startsOn.plusDays(days.toLong() - 1))
            assertThat(ReservationSchedule.window(p, now.plusWeeks(1)).startsOn).isEqualTo(window.startsOn.plusWeeks(1))
        }
        val p = policy().apply { active = false }
        assertThat(ReservationSchedule.availability(p, LocalDate.of(2026, 12, 9), now).third).isEqualTo("CREW_CLOSED")
    }
    @Test fun bookingPeriodUsesTheSameOpeningAndClosingForEveryNightAndBothActions() {
        val p = policy().apply {
            openDayOfWeek = DayOfWeek.SUNDAY; openOffsetDays = 8
            cancelCutoffMode = CancelCutoffMode.BOOKING_PERIOD
            cancelCutoffDayOfWeek = DayOfWeek.FRIDAY; cancelCutoffTimeKst = LocalTime.of(20, 0)
        }
        val open = LocalDateTime.of(2026, 12, 6, 20, 0)
        val close = LocalDateTime.of(2026, 12, 11, 20, 0)
        for (offset in 0L..6) {
            val date = LocalDate.of(2026, 12, 14).plusDays(offset)
            for (now in listOf(open.minusNanos(1), open, close.minusNanos(1), close, close.plusWeeks(1))) {
                assertThat(ReservationSchedule.cancellationAllowed(p, date, now))
                    .isEqualTo(ReservationSchedule.availability(p, date, now).first)
            }
            assertThat(ReservationSchedule.availability(p, date, open).first).isTrue()
            assertThat(ReservationSchedule.availability(p, date, close.minusNanos(1)).first).isTrue()
            assertThat(ReservationSchedule.availability(p, date, close).third).isEqualTo("BOOKING_CLOSED")
        }
        p.active = false
        assertThat(ReservationSchedule.cancellationAllowed(p, LocalDate.of(2026, 12, 14), open)).isFalse()
        p.active = true
        assertThat(ReservationSchedule.cancellationAllowed(p, LocalDate.of(2026, 12, 21), open)).isFalse()
    }

    @Test fun existingCancellationModesDoNotCloseNewBookingsOrFollowTheActiveSwitch() {
        val p = policy().apply { openDayOfWeek = null; openTimeKst = null; bookingWindowDays = 0 }
        val date = LocalDate.of(2026, 12, 20)
        val now = LocalDateTime.of(2026, 12, 12, 20, 0)
        p.cancelCutoffMode = CancelCutoffMode.PREVIOUS_WEEK
        assertThat(ReservationSchedule.availability(p, date, now).first).isTrue()
        assertThat(ReservationSchedule.cancellationAllowed(p, date, now)).isFalse()
        p.cancelCutoffMode = CancelCutoffMode.STAY_DATE; p.active = false
        assertThat(ReservationSchedule.cancellationAllowed(p, date, now)).isTrue()
    }
}
