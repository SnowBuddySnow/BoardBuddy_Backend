package com.boardbuddy.boardbuddyserver.reservation.domain

enum class ReservationStatus {
    PENDING_APPROVAL,
    CONFIRMED,
    WAITING,
    CANCELED,
    REJECTED;

    companion object {
        /** Ended bookings that no longer represent a stay or a request. */
        val INACTIVE: Set<ReservationStatus> = setOf(CANCELED, REJECTED)
    }
}
