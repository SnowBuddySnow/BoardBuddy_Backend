package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZonedDateTime

@Service
class SeasonHousePolicyService(
    private val access: SeasonPassService,
    private val seasonHouseService: SeasonHouseService,
    private val clock: Clock
) {
    @Transactional(readOnly = true)
    fun get(managerId: Long, crewId: Long): SeasonHouseMatrixService.PolicyView {
        access.requireManager(managerId, crewId)
        val link = seasonHouseService.requireActiveLinkForCrew(crewId)
        return SeasonHouseMatrixService.PolicyView.from(link.seasonHouse, link, exactCount = true)
    }

    @Transactional(readOnly = true)
    fun preview(managerId: Long, crewId: Long, command: SeasonHouseMatrixService.UpdatePolicyCommand): Preview {
        access.requireManager(managerId, crewId)
        val link = seasonHouseService.requireActiveLinkForCrew(crewId)
        val saved = link.seasonHouse
        require(command.openOffsetDays == null || command.openOffsetDays >= 0) { "숙박 시작까지의 일수는 0 이상이어야 합니다." }
        require(command.bookingWindowDays == null || command.bookingWindowDays in 0..366 || (command.bookingWindowDays == 367 && saved.effectiveBookingWindowDays() == 367 && command.alwaysOpen == true)) { "예약 가능 일수는 0~366일입니다." }
        require(command.cancelCutoffDayOffset == null || command.cancelCutoffDayOffset in -7..1) { "취소 기준은 숙박 7일 전부터 다음 날까지입니다." }
        // A detached value object: previewing must never dirty the managed season house.
        val house = SeasonHouse(
            name = saved.name, active = command.active ?: saved.active,
            openDayOfWeek = if (command.alwaysOpen == true) null else command.openDayOfWeek ?: saved.openDayOfWeek,
            openTimeKst = if (command.alwaysOpen == true) null else command.openTimeKst ?: saved.openTimeKst,
            openOffsetDays = command.openOffsetDays ?: saved.openOffsetDays,
            bookingWindowDays = if (command.bookingWindowDays == 367 && saved.effectiveBookingWindowDays() == 367) 366 else command.bookingWindowDays ?: saved.effectiveBookingWindowDays(),
            windowCountVersion = if (command.bookingWindowDays == 367 && saved.effectiveBookingWindowDays() == 367) 1 else 2,
            cancelCutoffMode = command.cancelCutoffMode ?: saved.cancelCutoffMode,
            cancelCutoffDayOfWeek = command.cancelCutoffDayOfWeek ?: saved.cancelCutoffDayOfWeek,
            cancelCutoffDayOffset = command.cancelCutoffDayOffset ?: saved.cancelCutoffDayOffset,
            cancelCutoffTimeKst = command.cancelCutoffTimeKst ?: saved.cancelCutoffTimeKst
        )
        val now = ZonedDateTime.now(clock).withZoneSameInstant(ReservationBookingService.KST).toLocalDateTime()
        val current = ReservationSchedule.window(house, now)
        val next = ReservationSchedule.next(house, now)
        val example = next ?: current
        return Preview(now, house.active, current, next, house.cancelCutoffDateTimeKst(example.startsOn))
    }

    data class Preview(
        val serverNowKst: LocalDateTime,
        val active: Boolean,
        val current: ReservationSchedule.Window,
        val next: ReservationSchedule.Window?,
        val exampleCancelCutoffAt: LocalDateTime
    )
}
