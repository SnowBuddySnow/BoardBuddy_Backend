package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrew
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseCrewRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType
import com.boardbuddy.boardbuddyserver.reservation.domain.StayCharge
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeKind
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayChargeRepository
import org.springframework.stereotype.Component

/**
 * Usage fees are owed only for a confirmed stay. Waiting and pending bookings hold no charge;
 * the charge is created when the booking is confirmed, including by waitlist promotion.
 * Callers own the enclosing transaction.
 */
@Component
class StayUsageCharges(
    private val charges: StayChargeRepository,
    private val houseCrews: SeasonHouseCrewRepository,
    private val passes: SeasonPassService
) {
    fun ensureForConfirmed(booking: ReservationBooking, link: SeasonHouseCrew? = null) {
        if (!booking.isConfirmed()) return
        val id = booking.id ?: return
        if (charges.findByReservationId(id).isPresent) return
        val crewLink = link ?: houseCrews.findByCrewIdAndStatus(booking.bookingCrew.id!!, SeasonHouseCrewStatus.ACTIVE).orElse(null)
        val payg = booking.memberSeasonPass?.passType == SeasonPassType.PAYG
        val fee = when {
            booking.guest != null -> crewLink?.guestPerNightFeeKrw ?: 0
            payg -> crewLink?.paygPerNightFeeKrw ?: 0
            else -> booking.memberSeasonPass?.perNightFeeKrw ?: 0
        }
        if (fee > 0 || payg) {
            charges.save(
                StayCharge(
                    chargeKind = StayChargeKind.STAY_USAGE_FEE,
                    reservation = booking,
                    amountKrw = fee,
                    paymentStatus = StayChargeStatus.UNPAID
                )
            )
        }
    }

    /** A waiter is charged under the pass valid when the seat is confirmed, not the one at application time. */
    fun onPromoted(booking: ReservationBooking) {
        val participant = booking.participantAccount
        if (participant != null) {
            passes.findActivePassForDate(booking.bookingCrew.id!!, participant.id!!, booking.reservationDay.reservationDate)
                ?.let { booking.memberSeasonPass = it }
        }
        ensureForConfirmed(booking)
    }
}
