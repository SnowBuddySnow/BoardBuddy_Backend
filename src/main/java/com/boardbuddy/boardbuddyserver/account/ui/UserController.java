package com.boardbuddy.boardbuddyserver.account.ui;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity;
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus;
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {

    private final AccountRepository accountRepository;
    private final AccountProfileRepository profileRepository;
    private final SocialIdentityRepository socialIdentityRepository;
    private final VerifiedPhoneIdentityRepository phoneIdentityRepository;
    private final CrewMembershipRepository membershipRepository;
    private final ReservationBookingRepository bookingRepository;

    @GetMapping("/me")
    @Transactional(readOnly = true)
    public ApiResponse<UserResponse> me(@CurrentAccount Long accountId) {
        Account account = requireAccount(accountId);
        AccountProfile profile = profileRepository.findByAccount(account).orElse(null);
        SocialIdentity identity = socialIdentityRepository.findAllByAccountId(accountId).stream().findFirst().orElse(null);
        VerifiedPhoneIdentity phone = phoneIdentityRepository.findByAccountId(accountId).orElse(null);
        CrewMembership membership = membershipRepository
                .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
                .orElse(null);
        return ApiResponse.success(200, "Current user", UserResponse.from(account, profile, identity, phone, membership));
    }

    @GetMapping("/me/reservations")
    @Transactional(readOnly = true)
    public ApiResponse<List<MyReservationResponse>> myReservations(@CurrentAccount Long accountId) {
        requireAccount(accountId);
        List<MyReservationResponse> reservations = bookingRepository
                .findAllByParticipantAccountIdAndStatusNotOrderByReservationDayReservationDateAsc(
                        accountId,
                        ReservationStatus.CANCELED
                )
                .stream()
                .map(MyReservationResponse::from)
                .toList();
        return ApiResponse.success(200, "Current reservations", reservations);
    }

    @DeleteMapping("/me")
    @Transactional
    public ApiResponse<Void> deleteMe(@CurrentAccount Long accountId) {
        Account account = requireAccount(accountId);
        account.delete();
        return ApiResponse.success(200, "Account deleted", null);
    }

    private Account requireAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
    }

    public record CrewSummary(Long crewId, String crewCode, String crewName) { }

    public record UserResponse(
            Long userId,
            String userCode,
            String name,
            String email,
            String role,
            String userType,
            String universityVerificationStatus,
            String birthDate,
            String school,
            String studentId,
            String gender,
            String phoneNumber,
            String profileImageUrl,
            String socialId,
            String socialProvider,
            boolean isRegistered,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            CrewSummary crew
    ) {
        static UserResponse from(
                Account account,
                AccountProfile profile,
                SocialIdentity identity,
                VerifiedPhoneIdentity phone,
                CrewMembership membership
        ) {
            return new UserResponse(
                    account.getId(),
                    account.getPublicCode(),
                    profile == null ? "" : profile.getDisplayName(),
                    profile == null || profile.getEmail() == null ? "" : profile.getEmail(),
                    membership == null ? "MEMBER" : membership.getRole().name(),
                    account.getUserType().name(),
                    account.getUniversityVerificationStatus().name(),
                    "",
                    profile == null || profile.getSchool() == null ? "" : profile.getSchool().getName(),
                    profile == null || profile.getStudentNumber() == null ? "" : profile.getStudentNumber(),
                    profile == null || profile.getGender() == null ? "" : profile.getGender().name(),
                    phone == null ? "" : phone.getNormalizedPhoneNumber(),
                    identity == null || identity.getProfileImageUrl() == null ? "" : identity.getProfileImageUrl(),
                    identity == null ? "" : identity.getProviderUserId(),
                    identity == null ? "" : identity.getProvider().name(),
                    account.isActive(),
                    account.getCreatedAt(),
                    account.getUpdatedAt(),
                    membership == null ? null : new CrewSummary(
                            membership.getCrew().getId(),
                            membership.getCrew().getPublicCode(),
                            membership.getCrew().getName()
                    )
            );
        }
    }

    public record MyReservationResponse(
            String date,
            String status,
            Long reservation_id,
            String reservation_code,
            Long crew_id,
            String crew_code,
            LocalDateTime created_at,
            boolean teaching,
            Integer waiting_order
    ) {
        static MyReservationResponse from(ReservationBooking booking) {
            return new MyReservationResponse(
                    booking.getReservationDay().getReservationDate().toString(),
                    booking.getStatus().name().toLowerCase(),
                    booking.getId(),
                    booking.getPublicCode(),
                    booking.getReservationDay().getCrew().getId(),
                    booking.getReservationDay().getCrew().getPublicCode(),
                    booking.getCreatedAt(),
                    Boolean.TRUE.equals(booking.getTeachingRequested()),
                    booking.getWaitlistPosition()
            );
        }
    }
}
