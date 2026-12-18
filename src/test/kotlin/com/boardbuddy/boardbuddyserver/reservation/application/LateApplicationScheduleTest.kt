package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.crew.domain.CancelCutoffMode
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationSchedule.BookingPhase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class LateApplicationScheduleTest {
    // Weekly opening on Sunday 20:00 for the stay week eight days later, closing the previous Friday 23:59.
    private fun house(mode: CancelCutoffMode = CancelCutoffMode.BOOKING_PERIOD, days: Int = 7) = SeasonHouse(
        name = "Late House",
        openDayOfWeek = DayOfWeek.SUNDAY, openTimeKst = LocalTime.of(20, 0), openOffsetDays = 8,
        bookingWindowDays = days, windowCountVersion = 2,
        cancelCutoffMode = mode, cancelCutoffDayOfWeek = DayOfWeek.FRIDAY, cancelCutoffTimeKst = LocalTime.of(23, 59),
        lateApplicationEnabled = true
    )

    private val monday = LocalDate.of(2026, 12, 14)

    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, day, hour, minute)

    @Test fun beforeTheDeadlineBookingIsRegular() {
        val decision = ReservationSchedule.booking(house(), monday, at(11, 23, 58), lateApplicationActive = true)
        assertThat(decision.phase).isEqualTo(BookingPhase.REGULAR)
    }

    @Test fun afterTheDeadlineOnlyAnActiveLateSettingReopensBookingAndNeverCancellation() {
        val h = house()
        val now = at(11, 23, 59)
        val off = ReservationSchedule.booking(h, monday, now, lateApplicationActive = false)
        assertThat(off.bookable).isFalse()
        assertThat(off.reason).isEqualTo("BOOKING_CLOSED")
        assertThat(ReservationSchedule.booking(h, monday, now, lateApplicationActive = true).phase).isEqualTo(BookingPhase.LATE)
        assertThat(ReservationSchedule.cancellationAllowed(h, monday, now)).isFalse()
        assertThat(ReservationSchedule.availability(h, monday, now).first).isFalse()
    }

    @Test fun theStayWeekStaysLateAfterTheWeeklyWindowRollsForward() {
        val h = house()
        val rolled = at(13, 20, 0)
        assertThat(ReservationSchedule.window(h, rolled).startsOn).isEqualTo(LocalDate.of(2026, 12, 21))
        assertThat(ReservationSchedule.booking(h, LocalDate.of(2026, 12, 15), rolled, true).phase).isEqualTo(BookingPhase.LATE)
        assertThat(ReservationSchedule.booking(h, LocalDate.of(2026, 12, 20), at(18, 9), true).phase).isEqualTo(BookingPhase.LATE)
        assertThat(ReservationSchedule.booking(h, LocalDate.of(2026, 12, 21), rolled, true).phase).isEqualTo(BookingPhase.REGULAR)
    }

    @Test fun sameDayBlockStartsAtMidnightOfTheStayDate() {
        val h = house().apply { lateApplicationSameDayBlocked = true }
        val blocked = ReservationSchedule.booking(h, monday, at(14, 0, 0), true)
        assertThat(blocked.bookable).isFalse()
        assertThat(blocked.reason).isEqualTo("SAME_DAY_BOOKING_CLOSED")
        assertThat(ReservationSchedule.booking(h, monday, at(13, 23, 59), true).phase).isEqualTo(BookingPhase.LATE)
        assertThat(ReservationSchedule.booking(h, monday.plusDays(1), at(14, 0, 0), true).phase).isEqualTo(BookingPhase.LATE)
        h.lateApplicationSameDayBlocked = false
        assertThat(ReservationSchedule.booking(h, monday, at(14, 12), true).phase).isEqualTo(BookingPhase.LATE)
    }

    @Test fun pastClosedAndUnopenedDatesNeverOpen() {
        val h = house()
        assertThat(ReservationSchedule.booking(h, monday, at(15, 0), true).reason).isEqualTo("PAST_DATE")
        assertThat(ReservationSchedule.booking(h, LocalDate.of(2026, 12, 28), at(13, 21), true).reason).isEqualTo("NOT_OPEN_YET")
        h.active = false
        assertThat(ReservationSchedule.booking(h, monday, at(12, 10), true).reason).isEqualTo("CREW_CLOSED")
    }

    @Test fun weeklyRolloverAppliesToCancellationOnlyModesButNeverToDatesNoCycleOffered() {
        val stayDate = house(CancelCutoffMode.STAY_DATE)
        assertThat(ReservationSchedule.booking(stayDate, LocalDate.of(2026, 12, 15), at(13, 20), true).phase).isEqualTo(BookingPhase.LATE)
        // A three-night window offers Monday to Wednesday only; Thursday was never open.
        val short = house(CancelCutoffMode.STAY_DATE, days = 3)
        assertThat(ReservationSchedule.booking(short, LocalDate.of(2026, 12, 16), at(13, 20), true).phase).isEqualTo(BookingPhase.LATE)
        assertThat(ReservationSchedule.booking(short, LocalDate.of(2026, 12, 17), at(13, 20), true).bookable).isFalse()
    }

    @Test fun alwaysOpenHousesWithoutABookingDeadlineAreUnaffected() {
        val h = house(CancelCutoffMode.STAY_DATE).apply { openDayOfWeek = null; openTimeKst = null }
        val now = at(14, 9)
        assertThat(ReservationSchedule.booking(h, monday, now, true).phase).isEqualTo(BookingPhase.REGULAR)
        assertThat(ReservationSchedule.booking(h, LocalDate.of(2026, 12, 30), now, true).reason).isEqualTo("NOT_OPEN_YET")
    }
}
