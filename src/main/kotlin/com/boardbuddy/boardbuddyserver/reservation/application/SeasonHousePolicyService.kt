package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHousePolicy
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZonedDateTime

@Service
class SeasonHousePolicyService(
    private val access: SeasonPassService,
    private val crews: CoreCrewRepository,
    private val clock: Clock
) {
    @Transactional(readOnly = true)
    fun get(managerId: Long, crewId: Long): SeasonHouseMatrixService.PolicyView {
        access.requireManager(managerId, crewId)
        return SeasonHouseMatrixService.PolicyView.from(crews.findById(crewId).orElseThrow().requirePolicy(), exactCount = true)
    }

    @Transactional(readOnly = true)
    fun preview(managerId: Long, crewId: Long, command: SeasonHouseMatrixService.UpdatePolicyCommand): Preview {
        access.requireManager(managerId, crewId)
        val crew = crews.findById(crewId).orElseThrow()
        val saved = crew.requirePolicy()
        require(command.openOffsetDays == null || command.openOffsetDays >= 0) { "숙박 시작까지의 일수는 0 이상이어야 합니다." }
        require(command.bookingWindowDays == null || command.bookingWindowDays in 0..366 || (command.bookingWindowDays == 367 && saved.effectiveBookingWindowDays() == 367 && command.alwaysOpen == true)) { "예약 가능 일수는 0~366일입니다." }
        require(command.cancelCutoffDayOffset == null || command.cancelCutoffDayOffset in -7..1) { "취소 기준은 숙박 7일 전부터 다음 날까지입니다." }
        // A detached value object: previewing must never dirty the managed policy.
        val policy = SeasonHousePolicy(
            crew = crew, active = command.active ?: saved.active,
            openDayOfWeek = if (command.alwaysOpen == true) null else command.openDayOfWeek ?: saved.openDayOfWeek,
            openTimeKst = if (command.alwaysOpen == true) null else command.openTimeKst ?: saved.openTimeKst,
            openOffsetDays = command.openOffsetDays ?: saved.openOffsetDays,
            bookingWindowDays = if (command.bookingWindowDays == 367 && saved.effectiveBookingWindowDays() == 367) 366 else command.bookingWindowDays ?: saved.effectiveBookingWindowDays(),
            windowCountVersion = if (command.bookingWindowDays == 367 && saved.effectiveBookingWindowDays() == 367) 1 else 2,
            cancelCutoffDayOffset = command.cancelCutoffDayOffset ?: saved.cancelCutoffDayOffset,
            cancelCutoffTimeKst = command.cancelCutoffTimeKst ?: saved.cancelCutoffTimeKst
        )
        val now = ZonedDateTime.now(clock).withZoneSameInstant(ReservationBookingService.KST).toLocalDateTime()
        val current = ReservationSchedule.window(policy, now)
        val next = ReservationSchedule.next(policy, now)
        val example = next ?: current
        return Preview(now, policy.active, current, next, policy.cancelCutoffDateTimeKst(example.startsOn))
    }

    data class Preview(
        val serverNowKst: LocalDateTime,
        val active: Boolean,
        val current: ReservationSchedule.Window,
        val next: ReservationSchedule.Window?,
        val exampleCancelCutoffAt: LocalDateTime
    )
}
