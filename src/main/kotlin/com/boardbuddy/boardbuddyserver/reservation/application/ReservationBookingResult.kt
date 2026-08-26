package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus

data class ReservationBookingResult(
    val reservationId: Long?,
    val reservationCode: String?,
    val status: ReservationStatus,
    val waitlistPosition: Int?,
    val attempts: Int
)
