package com.boardbuddy.boardbuddyserver.reservation.application;

import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus;

public record ReservationBookingResult(
        Long reservationId,
        String reservationCode,
        ReservationStatus status,
        Integer waitlistPosition,
        int attempts
) {
}
