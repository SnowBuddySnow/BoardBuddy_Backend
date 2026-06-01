package com.boardbuddy.boardbuddyserver.reservation.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationBookingResult;
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationBookingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/crews/{crewId}/reservations")
@RequiredArgsConstructor
public class ReservationApiController {

    private final ReservationBookingService reservationBookingService;

    @PostMapping
    public ResponseEntity<ApiResponse<ReservationCreateResponse>> reserve(
            @PathVariable Long crewId,
            @CurrentAccount Long accountId,
            @Valid @RequestBody ReservationCreateRequest request
    ) {
        List<ReservationResultResponse> results = request.dates().stream()
                .map(date -> ReservationResultResponse.from(
                        date,
                        reservationBookingService.reserveMember(accountId, crewId, date)
                ))
                .toList();

        ReservationCreateResponse response = new ReservationCreateResponse(crewId, accountId, results);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Reservation request processed", response));
    }

    public record ReservationCreateRequest(
            @NotEmpty List<@NotNull LocalDate> dates
    ) {
    }

    public record ReservationCreateResponse(
            Long crewId,
            Long accountId,
            List<ReservationResultResponse> results
    ) {
    }

    public record ReservationResultResponse(
            LocalDate date,
            Long reservationId,
            ReservationStatus status,
            int attempts
    ) {
        static ReservationResultResponse from(LocalDate date, ReservationBookingResult result) {
            return new ReservationResultResponse(date, result.reservationId(), result.status(), result.attempts());
        }
    }
}
