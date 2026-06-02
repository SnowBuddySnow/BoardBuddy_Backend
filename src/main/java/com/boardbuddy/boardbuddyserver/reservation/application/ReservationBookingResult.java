package com.boardbuddy.boardbuddyserver.reservation.application;

import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus;

public record ReservationBookingResult(
        Long reservationId,
        ReservationStatus status,
        Integer waitlistPosition,
        int attempts
) {
}
