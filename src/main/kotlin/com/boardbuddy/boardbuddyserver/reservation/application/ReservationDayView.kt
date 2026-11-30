package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.StayCharge
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus
import java.time.LocalDateTime
import java.time.LocalDate

data class ReservationDayView(
    val reservationDayId: Long?,
    val crewId: Long?,
    val reservationDate: LocalDate,
    val capacityLimited: Boolean?,
    val capacity: Int?,
    val confirmedCount: Long,
    val waitingCount: Long,
    val canManageReservations: Boolean,
    val reservations: List<ReservationBookingView>,
    val bookable: Boolean = false,
    val opensAt: java.time.LocalDateTime? = null,
    val unavailableReason: String? = null
) {
    companion object {
        fun from(
            reservationDay: ReservationDay,
            canManageReservations: Boolean,
            chargePayments: Map<Long, PaymentStatus> = emptyMap(),
            settlements: Map<Long, StayCharge> = emptyMap()
        ): ReservationDayView {
            return ReservationDayView(
                reservationDayId = reservationDay.id,
                crewId = reservationDay.crew.id,
                reservationDate = reservationDay.reservationDate,
                capacityLimited = reservationDay.crew.capacityLimited,
                capacity = reservationDay.crew.dailyCapacity,
                confirmedCount = reservationDay.confirmedCount(),
                waitingCount = reservationDay.waitingCount(),
                canManageReservations = canManageReservations,
                reservations = reservationDay.bookings
                    .sortedWith(
                        compareBy<ReservationBooking> { it.status }
                            .thenBy(nullsLast()) { it.waitlistPosition }
                            .thenBy(nullsLast()) { it.createdAt }
                            .thenBy(nullsLast()) { it.id }
                    )
                    .map { booking ->
                        ReservationBookingView.from(
                            booking,
                            canManageReservations,
                            booking.id?.let { chargePayments[it] },
                            booking.id?.let { settlements[it] }
                        )
                    }
            )
        }
    }

    data class ReservationBookingView(
        val reservationId: Long?,
        val reservationCode: String?,
        val participantAccountId: Long?,
        val guestId: Long?,
        val requestedByAccountId: Long?,
        val status: ReservationStatus,
        val waitlistPosition: Int?,
        val paymentStatus: PaymentStatus?,
        val managerMemo: String?,
        val memberRole: String? = null,
        val teachingRequested: Boolean = false,
        val participantName: String? = null,
        val stayCompleted: Boolean = false,
        val settlementStatus: StayChargeStatus? = null,
        val settlementUpdatedAt: LocalDateTime? = null
    ) {
        companion object {
            fun from(
                booking: ReservationBooking,
                includeManagementDetails: Boolean,
                paymentStatus: PaymentStatus? = null,
                settlement: StayCharge? = null
            ): ReservationBookingView {
                return ReservationBookingView(
                    reservationId = booking.id,
                    reservationCode = booking.publicCode,
                    participantAccountId = booking.participantAccount?.id,
                    guestId = booking.guest?.id,
                    requestedByAccountId = booking.requestedByAccount.id,
                    status = booking.status,
                    waitlistPosition = booking.waitlistPosition,
                    paymentStatus = if (includeManagementDetails) paymentStatus else null,
                    managerMemo = if (includeManagementDetails) booking.managerMemo else null,
                    teachingRequested = booking.teachingRequested,
                    participantName = booking.guest?.name,
                    stayCompleted = booking.stayCompleted,
                    settlementStatus = if (includeManagementDetails) settlement?.paymentStatus else null,
                    settlementUpdatedAt = if (includeManagementDetails) settlement?.updatedAt?.truncatedTo(java.time.temporal.ChronoUnit.MICROS) else null
                )
            }
        }
    }
}
