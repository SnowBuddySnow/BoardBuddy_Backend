package com.boardbuddy.boardbuddyserver.reservation.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationBookingResult;
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationDayView;
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationBookingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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
                .map(date -> reserveOneDate(crewId, accountId, request.guestId(), date))
                .toList();

        ReservationCreateResponse response = new ReservationCreateResponse(crewId, accountId, results);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Reservation request processed", response));
    }

    @DeleteMapping("/{reservationId}")
    public ResponseEntity<ApiResponse<ReservationResultResponse>> cancel(
            @PathVariable Long crewId,
            @PathVariable Long reservationId,
            @CurrentAccount Long accountId
    ) {
        ReservationBookingResult result = reservationBookingService.cancelReservation(accountId, crewId, reservationId);
        return ResponseEntity.ok(ApiResponse.success(200, "Reservation canceled",
                ReservationResultResponse.from(null, result)));
    }

    @PatchMapping("/{reservationId}/management")
    public ResponseEntity<ApiResponse<ReservationManagementResponse>> updateManagementDetails(
            @PathVariable Long crewId,
            @PathVariable Long reservationId,
            @CurrentAccount Long accountId,
            @Valid @RequestBody UpdateReservationManagementRequest request
    ) {
        ReservationBooking booking = reservationBookingService.updateReservationManagementDetails(
                accountId, crewId, reservationId, request.paymentStatus(), request.managerMemo()
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Reservation management details updated",
                ReservationManagementResponse.from(booking)));
    }

    @PostMapping("/{reservationId}/teaching")
    public ResponseEntity<ApiResponse<Void>> requestTeaching(
            @PathVariable Long crewId,
            @PathVariable Long reservationId,
            @CurrentAccount Long accountId
    ) {
        reservationBookingService.updateTeachingRequest(accountId, crewId, reservationId, true);
        return ResponseEntity.ok(ApiResponse.success(200, "Teaching requested", null));
    }

    @DeleteMapping("/{reservationId}/teaching")
    public ResponseEntity<ApiResponse<Void>> withdrawTeaching(
            @PathVariable Long crewId,
            @PathVariable Long reservationId,
            @CurrentAccount Long accountId
    ) {
        reservationBookingService.updateTeachingRequest(accountId, crewId, reservationId, false);
        return ResponseEntity.ok(ApiResponse.success(200, "Teaching request withdrawn", null));
    }

    @GetMapping("/days")
    public ResponseEntity<ApiResponse<List<ReservationDayResponse>>> listDays(
            @PathVariable Long crewId,
            @CurrentAccount Long accountId,
            @RequestParam LocalDate from,
            @RequestParam LocalDate to
    ) {
        List<ReservationDayResponse> response = reservationBookingService.listReservationDays(accountId, crewId, from, to).stream()
                .map(ReservationDayResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Reservation days found", response));
    }

    @PostMapping("/days/prepare")
    public ResponseEntity<ApiResponse<List<ReservationDayResponse>>> prepareDays(
            @PathVariable Long crewId,
            @CurrentAccount Long accountId,
            @Valid @RequestBody ReservationDaysPrepareRequest request
    ) {
        List<ReservationDayResponse> response = reservationBookingService.prepareReservationDays(
                        accountId,
                        crewId,
                        request.from(),
                        request.to()
                ).stream()
                .map(ReservationDayResponse::from)
                .toList();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Reservation days prepared", response));
    }

    @GetMapping("/days/{reservationDate}")
    public ResponseEntity<ApiResponse<ReservationDayResponse>> getDay(
            @PathVariable Long crewId,
            @PathVariable LocalDate reservationDate,
            @CurrentAccount Long accountId
    ) {
        ReservationDayResponse response = ReservationDayResponse.from(
                reservationBookingService.getReservationDay(accountId, crewId, reservationDate)
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Reservation day found", response));
    }

    private ReservationResultResponse reserveOneDate(Long crewId, Long accountId, Long guestId, LocalDate date) {
        try {
            ReservationBookingResult result = guestId == null
                    ? reservationBookingService.reserveMember(accountId, crewId, date)
                    : reservationBookingService.reserveGuest(accountId, crewId, date, guestId);
            return ReservationResultResponse.from(date, result);
        } catch (RuntimeException ex) {
            return ReservationResultResponse.failed(date, ex.getMessage());
        }
    }

    public record ReservationCreateRequest(
            @NotEmpty List<@NotNull LocalDate> dates,
            Long guestId
    ) {
    }

    public record ReservationDaysPrepareRequest(
            @NotNull LocalDate from,
            @NotNull LocalDate to
    ) {
    }

    public record UpdateReservationManagementRequest(
            PaymentStatus paymentStatus,
            @Size(max = 1000) String managerMemo
    ) {
    }

    public record ReservationManagementResponse(
            Long reservationId,
            String reservationCode,
            PaymentStatus paymentStatus,
            String managerMemo
    ) {
        static ReservationManagementResponse from(ReservationBooking booking) {
            return new ReservationManagementResponse(
                    booking.getId(), booking.getPublicCode(), booking.getPaymentStatus(), booking.getManagerMemo()
            );
        }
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
            String reservationCode,
            ReservationStatus status,
            Integer waitlistPosition,
            int attempts,
            boolean success,
            String message
    ) {
        static ReservationResultResponse from(LocalDate date, ReservationBookingResult result) {
            return new ReservationResultResponse(
                    date,
                    result.reservationId(),
                    result.reservationCode(),
                    result.status(),
                    result.waitlistPosition(),
                    result.attempts(),
                    true,
                    null
            );
        }

        static ReservationResultResponse failed(LocalDate date, String message) {
            return new ReservationResultResponse(date, null, null, null, null, 0, false, message);
        }
    }

    public record ReservationDayResponse(
            Long reservationDayId,
            Long crewId,
            LocalDate reservationDate,
            Boolean capacityLimited,
            Integer capacity,
            long confirmedCount,
            long waitingCount,
            boolean canManageReservations,
            List<ReservationBookingResponse> reservations
    ) {
        static ReservationDayResponse from(ReservationDayView view) {
            return new ReservationDayResponse(
                    view.reservationDayId(),
                    view.crewId(),
                    view.reservationDate(),
                    view.capacityLimited(),
                    view.capacity(),
                    view.confirmedCount(),
                    view.waitingCount(),
                    view.canManageReservations(),
                    view.reservations().stream()
                            .map(ReservationBookingResponse::from)
                            .toList()
            );
        }
    }

    public record ReservationBookingResponse(
            Long reservationId,
            String reservationCode,
            Long participantAccountId,
            Long guestId,
            Long requestedByAccountId,
            ReservationStatus status,
            Integer waitlistPosition,
            PaymentStatus paymentStatus,
            String managerMemo
    ) {
        static ReservationBookingResponse from(ReservationDayView.ReservationBookingView view) {
            return new ReservationBookingResponse(
                    view.reservationId(),
                    view.reservationCode(),
                    view.participantAccountId(),
                    view.guestId(),
                    view.requestedByAccountId(),
                    view.status(),
                    view.waitlistPosition(),
                    view.paymentStatus(),
                    view.managerMemo()
            );
        }
    }
}
