package com.boardbuddy.boardbuddyserver.service.foundation;

import com.boardbuddy.boardbuddyserver.domain.foundation.ReservationStatus;

public record ReservationBookingResult(
        Long reservationId,
        ReservationStatus status,
        int attempts
) {
}
