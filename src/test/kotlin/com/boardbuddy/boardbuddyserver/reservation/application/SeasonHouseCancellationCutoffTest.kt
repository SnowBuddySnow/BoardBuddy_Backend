package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.crew.domain.CancelCutoffMode
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

class SeasonHouseCancellationCutoffTest {
    @Test fun allSevenNightsShareThePreviousFridayAndNextMondayStartsANewWeek() {
        val house = SeasonHouse(name = "Weekly", cancelCutoffMode = CancelCutoffMode.PREVIOUS_WEEK,
            cancelCutoffTimeKst = LocalTime.of(23, 59))
        val monday = LocalDate.of(2026, 12, 14)
        (0L..6).forEach { offset ->
            assertThat(house.cancelCutoffDateTimeKst(monday.plusDays(offset)))
                .isEqualTo(LocalDate.of(2026, 12, 11).atTime(23, 59))
        }
        assertThat(house.cancelCutoffDateTimeKst(monday.plusWeeks(1)))
            .isEqualTo(LocalDate.of(2026, 12, 18).atTime(23, 59))
    }

    @Test fun everyWeekdayHandlesYearAndLeapMonthBoundariesWithoutDependingOnOpeningSettings() {
        val house = SeasonHouse(name = "Weekly", cancelCutoffMode = CancelCutoffMode.PREVIOUS_WEEK)
        for (date in listOf(LocalDate.of(2027, 1, 1), LocalDate.of(2028, 3, 5))) {
            val previousMonday = if (date.year == 2027) LocalDate.of(2026, 12, 21) else LocalDate.of(2028, 2, 21)
            for (day in DayOfWeek.entries) {
                house.cancelCutoffDayOfWeek = day
                assertThat(house.cancelCutoffDateTimeKst(date).toLocalDate())
                    .isEqualTo(previousMonday.plusDays(day.value.toLong() - 1))
            }
        }
    }

    @Test fun existingDailyOffsetsAndSwitchingBackRetainTheirMeaning() {
        val house = SeasonHouse(name = "Daily", cancelCutoffDayOfWeek = DayOfWeek.SUNDAY)
        val date = LocalDate.of(2026, 12, 20)
        for (offset in -7..1) {
            house.cancelCutoffDayOffset = offset
            assertThat(house.cancelCutoffDateTimeKst(date)).isEqualTo(date.plusDays(offset.toLong()).atTime(4, 0))
        }
        house.cancelCutoffMode = CancelCutoffMode.PREVIOUS_WEEK
        assertThat(house.cancelCutoffDateTimeKst(date)).isEqualTo(LocalDate.of(2026, 12, 13).atTime(4, 0))
        house.cancelCutoffMode = CancelCutoffMode.STAY_DATE
        assertThat(house.cancelCutoffDateTimeKst(date)).isEqualTo(date.plusDays(1).atTime(4, 0))
    }
}
