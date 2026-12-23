package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.notification.application.PushOutbox
import com.boardbuddy.boardbuddyserver.notification.domain.*
import com.boardbuddy.boardbuddyserver.notification.infrastructure.*
import com.boardbuddy.boardbuddyserver.reservation.domain.*
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayNotificationJobRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime
import java.time.LocalTime

@Service
class StayNotificationService(
    private val jobs: StayNotificationJobRepository,
    private val messages: NotificationMessageRepository,
    private val targets: NotificationAccountTargetRepository,
    private val push: PushOutbox,
    private val clock: Clock
) {
    // Stored atomically with the reservation. Delivery failures are retried by the scheduler.
    fun enqueue(booking: ReservationBooking, promoted: Boolean = false) {
        if (promoted) add(booking, "RESERVATION_PROMOTED", LocalDateTime.now(clock))
        add(booking, "STAY_REMINDER", booking.reservationDay.reservationDate.atTime(LocalTime.of(10, 0)))
    }
    private fun add(booking: ReservationBooking, type: String, due: LocalDateTime) {
        if (!jobs.existsByReservationIdAndType(booking.id!!, type)) jobs.save(StayNotificationJob(reservation = booking, type = type, dueAt = due))
    }
    @Transactional
    fun retryLater(id: Long) {
        val job = jobs.lockJob(id) ?: return
        if (job.processedAt != null) return
        job.attempts += 1
        job.dueAt = LocalDateTime.now(clock).plusSeconds(minOf(900L, 15L * (1L shl minOf(6, job.attempts))))
    }

    @Transactional
    fun deliver(id: Long) {
        val job = jobs.lockJob(id) ?: return
        if (job.processedAt != null || job.dueAt > LocalDateTime.now(clock)) return
        val booking = job.reservation
        if (booking.isConfirmed() && !booking.reservationDay.reservationDate.isBefore(LocalDateTime.now(clock).toLocalDate())) {
            val date = booking.reservationDay.reservationDate
            val promoted = job.type == "RESERVATION_PROMOTED"
            val message = messages.save(NotificationMessage(type = job.type, senderType = NotificationSenderType.SYSTEM,
                title = if (promoted) "대기 중인 예약이 확정됐어요" else "오늘은 시즌방 숙박일이에요",
                body = "${booking.reservationDay.seasonHouse.name} (${booking.bookingCrew.name}) · ${date.monthValue}월 ${date.dayOfMonth}일 숙박 예약" +
                    (if (promoted) "이 대기에서 확정으로 변경됐어요. " else "을 확인해 주세요. ") +
                    "자정 이후 입실해도 밤을 보내는 숙박일의 예약이 필요합니다.",
                contextCrewId = booking.bookingCrew.id, contextSeasonHouseId = booking.reservationDay.seasonHouse.id, contextDate = date, actionUrl = "?view=my_reservations&date=$date", publishedAt = LocalDateTime.now(clock), channels = linkedSetOf(NotificationChannel.IN_APP)))
            targets.save(NotificationAccountTarget(message, booking.participantAccount ?: booking.requestedByAccount))
            push.enqueueMemberAlert(message)
        }
        job.processedAt = LocalDateTime.now(clock)
    }
}
