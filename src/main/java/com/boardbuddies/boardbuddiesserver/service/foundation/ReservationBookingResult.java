package com.boardbuddies.boardbuddiesserver.service.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationStatus;

public record ReservationBookingResult(
        Long reservationId,
        ReservationStatus status,
        int attempts
) {
}
