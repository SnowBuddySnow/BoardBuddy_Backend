package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.notification.application.PushOutbox
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationAccountTarget
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationChannel
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationMessage
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationSenderType
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationAccountTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationMessageRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Managers get in-app requests. Member results may also trigger a generic push. */
@Component
class LateApplicationNotifications(
    private val memberships: CrewMembershipRepository,
    private val messages: NotificationMessageRepository,
    private val targets: NotificationAccountTargetRepository,
    private val push: PushOutbox,
    private val clock: Clock
) {
    fun requested(booking: ReservationBooking) {
        val crewId = booking.bookingCrew.id ?: return
        val managers = memberships.findAllByCrewIdAndStatus(crewId, CrewMembershipStatus.ACTIVE)
            .filter { it.hasManagerAccess() }.map { it.account }.distinctBy { it.id }
        val who = if (booking.guest != null) "게스트" else "부원"
        send(
            "RESERVATION_APPROVAL_REQUESTED", managers,
            "마감 후 추가 신청이 들어왔어요",
            "${day(booking)} 시즌방에 $who 추가 신청이 들어왔어요. 확인 후 승인하거나 반려해 주세요.",
            "?view=operations_center"
        )
    }

    fun reviewed(booking: ReservationBooking, approved: Boolean) {
        val recipient = booking.participantAccount ?: booking.requestedByAccount
        // A sponsor's personal calendar does not list guest stays, so guest notices carry no link.
        val subject = booking.guest?.let { "게스트 ${it.name}님의 " } ?: ""
        send(
            if (approved) "RESERVATION_APPROVED" else "RESERVATION_REJECTED", listOf(recipient),
            if (approved) "추가 신청이 승인됐어요" else "추가 신청이 반려됐어요",
            if (approved) "$subject${day(booking)} 시즌방 예약이 확정됐어요."
            else "$subject${day(booking)} 시즌방 추가 신청이 반려됐어요. 자세한 내용은 운영진에게 문의해 주세요.",
            if (booking.guest == null) "?view=my_reservations&date=${booking.reservationDay.reservationDate}" else null,
            memberAlert = true
        )
    }

    private fun day(booking: ReservationBooking) =
        booking.reservationDay.reservationDate.format(DateTimeFormatter.ofPattern("M월 d일"))

    private fun send(type: String, recipients: List<Account>, title: String, body: String, actionUrl: String?, memberAlert: Boolean = false) {
        if (recipients.isEmpty()) return
        val message = messages.save(
            NotificationMessage(
                type = type,
                senderType = NotificationSenderType.SYSTEM,
                title = title,
                body = body,
                actionUrl = actionUrl,
                publishedAt = LocalDateTime.now(clock),
                channels = linkedSetOf(NotificationChannel.IN_APP)
            )
        )
        recipients.forEach { targets.save(NotificationAccountTarget(message, it)) }
        if (memberAlert) push.enqueueMemberAlert(message)
    }
}
