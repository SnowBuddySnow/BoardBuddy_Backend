package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayChargeRepository
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

private val KST: ZoneId = ZoneId.of("Asia/Seoul")

/** Shared transactional cancellation path. Callers own authorization and the enclosing transaction. */
@Service
class ReservationCancellationService(
    private val days: ReservationDayRepository,
    private val charges: StayChargeRepository,
    private val passes: SeasonPassService,
    private val notifications: StayNotificationService,
    private val usageCharges: StayUsageCharges,
    private val clock: Clock
) {
    fun lockDayForBooking(reservationId: Long): ReservationDay {
        val dayId = days.findDayIdByBookingId(reservationId)
            ?: throw IllegalArgumentException("Reservation not found: $reservationId")
        return lockDay(dayId)
    }

    fun lockDay(dayId: Long): ReservationDay = days.lockById(dayId)
        .orElseThrow { IllegalArgumentException("Reservation day not found: $dayId") }

    fun cancelLocked(
        day: ReservationDay,
        reservationIds: List<Long>,
        actor: Account,
        allowManagerOverride: Boolean,
        guaranteedByCrew: Map<Long, Int>,
        eligibleCrewIds: Set<Long>? = null
    ): List<ReservationBooking> {
        val waitingBefore = day.bookings.filter { it.isWaiting() }.mapNotNull { it.id }.toSet()
        // Correcting a night that already passed must not hand it to a waiter who never stayed.
        val past = day.reservationDate.isBefore(LocalDate.ofInstant(clock.instant(), KST))
        val eligible: (ReservationBooking) -> Boolean = { candidate ->
            !past && (eligibleCrewIds == null || candidate.bookingCrew.id in eligibleCrewIds) &&
                (candidate.participantAccount?.let {
                    passes.canConfirm(candidate.bookingCrew.id!!, it.id!!, day.reservationDate)
                } ?: true)
        }
        val canceled = reservationIds.map { id ->
            day.cancelBooking(id, actor, allowManagerOverride, guaranteedByCrew, eligible)
        }
        // Release all seats made available by a bulk disconnect, including the removed crew's guarantee.
        day.promoteAvailable(guaranteedByCrew, eligible)
        day.touchForOptimisticLock()
        canceled.forEach { booking ->
            charges.findByReservationId(booking.id!!).orElse(null)?.let { charge ->
                // A cancellation removes outstanding usage debt. Preserve paid/waived/refunded
                // settlement history; cancellation does not assert that a money refund happened.
                if (charge.paymentStatus == StayChargeStatus.UNPAID) charges.delete(charge)
            }
        }
        days.saveAndFlush(day)
        val promoted = day.bookings.filter { it.id in waitingBefore && it.isConfirmed() }
        promoted.forEach { usageCharges.onPromoted(it) }
        if (promoted.isNotEmpty()) days.saveAndFlush(day)
        promoted.forEach { notifications.enqueue(it, promoted = true) }
        return canceled
    }
}
