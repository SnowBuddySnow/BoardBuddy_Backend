package com.boardbuddy.boardbuddyserver.reservation.ui;

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest;
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/api/guests")
@RequiredArgsConstructor
public class GuestController {

    private final ReservationGuestRepository guestRepository;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public ApiResponse<GuestResponse> register(@Valid @RequestBody GuestRequest request) {
        String name = request.name().trim();
        String phoneNumber = request.phoneNumber().replaceAll("[^0-9]", "");
        ReservationGuest guest = guestRepository.findByNameAndPhoneNumber(name, phoneNumber)
                .orElseGet(() -> guestRepository.save(ReservationGuest.builder()
                        .name(name)
                        .phoneNumber(phoneNumber)
                        .build()));
        return ApiResponse.success(201, "Guest registered", GuestResponse.from(guest));
    }

    public record GuestRequest(
            @NotBlank @Size(max = 50) String name,
            @NotBlank @Pattern(regexp = "[0-9 -]{10,20}") String phoneNumber
    ) { }

    public record GuestResponse(Long id, String guestCode, String name, String phoneNumber, LocalDateTime createdAt) {
        static GuestResponse from(ReservationGuest guest) {
            return new GuestResponse(
                    guest.getId(), guest.getPublicCode(), guest.getName(), guest.getPhoneNumber(), guest.getCreatedAt()
            );
        }
    }
}
