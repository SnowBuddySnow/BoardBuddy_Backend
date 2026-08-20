package com.boardbuddy.boardbuddyserver.account.ui;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender;
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.account.application.AccountProfileCommand;
import com.boardbuddy.boardbuddyserver.account.application.AccountService;
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService;
import com.boardbuddy.boardbuddyserver.account.application.SocialAccountCommand;
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService;
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationResult;
import com.boardbuddy.boardbuddyserver.account.application.ProfileTypeConfirmationCommand;
import com.boardbuddy.boardbuddyserver.account.application.SchoolEmailVerificationService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.Optional;

@RestController
@RequestMapping("/api/accounts")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;
    private final FoundationJwtService jwtService;
    private final PhoneVerificationService phoneVerificationService;
    private final SchoolEmailVerificationService schoolEmailVerificationService;

    @PostMapping("/social")
    public ResponseEntity<ApiResponse<AccountResponse>> registerOrFindSocialAccount(
            @Valid @RequestBody SocialAccountRequest request
    ) {
        Account account = accountService.registerOrFindSocialAccount(new SocialAccountCommand(
                request.provider(),
                request.providerUserId(),
                request.email(),
                request.profileImageUrl()
        ));

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Account resolved", AccountResponse.from(
                        account,
                        jwtService.generateAccessToken(account.getId())
                )));
    }

    @PutMapping("/{accountId}/profile")
    @Transactional
    public ResponseEntity<ApiResponse<AccountProfileResponse>> completeProfile(
            @PathVariable Long accountId,
            @CurrentAccount Long currentAccountId,
            @Valid @RequestBody AccountProfileRequest request
    ) {
        if (!accountId.equals(currentAccountId)) {
            throw new IllegalStateException("Cannot update another account profile");
        }
        AccountProfile profile = accountService.completeProfile(accountId, new AccountProfileCommand(
                request.userType(),
                request.displayName(),
                request.email(),
                request.schoolId(),
                request.studentNumber(),
                request.gender(),
                request.phoneNumber()
        ));

        Optional<SchoolEmailVerificationService.ChallengeStarted> schoolChallenge =
                profile.getAccount().getUserType() == AccountType.KUSBF
                        ? schoolEmailVerificationService.startIfConfigured(accountId)
                        : Optional.empty();
        return ResponseEntity.ok(ApiResponse.success(200, "Profile completed", AccountProfileResponse.from(
                profile,
                jwtService.generateAccessToken(accountId),
                jwtService.generateRefreshToken(accountId),
                schoolChallenge.orElse(null)
        )));
    }

    @PutMapping("/profile-type")
    @Transactional
    public ResponseEntity<ApiResponse<ProfileTypeResponse>> confirmProfileType(
            @CurrentAccount Long accountId,
            @Valid @RequestBody ProfileTypeRequest request
    ) {
        AccountProfile profile = accountService.confirmProfileType(accountId, new ProfileTypeConfirmationCommand(
                request.userType(),
                request.displayName(),
                request.email(),
                request.schoolId(),
                request.studentNumber()
        ));
        Optional<SchoolEmailVerificationService.ChallengeStarted> schoolChallenge =
                profile.getAccount().getUserType() == AccountType.KUSBF
                        ? schoolEmailVerificationService.startIfConfigured(accountId)
                        : Optional.empty();
        return ResponseEntity.ok(ApiResponse.success(200, "Profile type confirmed",
                ProfileTypeResponse.from(profile, schoolChallenge.orElse(null))));
    }

    @PostMapping("/phone-verifications")
    public ResponseEntity<ApiResponse<PhoneChallengeResponse>> startPhoneVerification(
            @CurrentAccount Long accountId,
            @Valid @RequestBody StartPhoneVerificationRequest request
    ) {
        PhoneVerificationService.ChallengeStarted started =
                phoneVerificationService.start(accountId, request.phoneNumber());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.success(202,
                "Phone verification code requested",
                new PhoneChallengeResponse(
                        started.challengeId(),
                        started.expiresInSeconds(),
                        started.retryAfterSeconds()
                )));
    }

    @PostMapping("/phone-verifications/{challengeId}/confirm")
    public ResponseEntity<ApiResponse<PhoneVerificationResponse>> confirmPhoneVerification(
            @CurrentAccount Long accountId,
            @PathVariable String challengeId,
            @Valid @RequestBody ConfirmPhoneVerificationRequest request
    ) {
        PhoneVerificationResult result = phoneVerificationService.confirm(accountId, challengeId, request.code());
        return ResponseEntity.ok(ApiResponse.success(200, "Phone number verified",
                PhoneVerificationResponse.from(result)));
    }

    @PostMapping("/school-email-verifications")
    public ResponseEntity<ApiResponse<SchoolEmailChallengeResponse>> startSchoolEmailVerification(
            @CurrentAccount Long accountId,
            @Valid @RequestBody(required = false) StartSchoolEmailVerificationRequest request
    ) {
        SchoolEmailVerificationService.ChallengeStarted started = schoolEmailVerificationService.start(
                accountId, request == null ? null : request.email());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.success(202,
                "School verification email sent", SchoolEmailChallengeResponse.from(started)));
    }

    @GetMapping("/school-email-verifications/status")
    public ApiResponse<SchoolEmailVerificationStatusResponse> schoolEmailVerificationStatus(
            @CurrentAccount Long accountId
    ) {
        return ApiResponse.success(200, "School email verification status",
                SchoolEmailVerificationStatusResponse.from(schoolEmailVerificationService.status(accountId)));
    }

    @PostMapping("/school-email-verifications/{challengeId}/confirm")
    public ApiResponse<SchoolEmailVerificationResponse> confirmSchoolEmailVerification(
            @CurrentAccount Long accountId,
            @PathVariable String challengeId,
            @Valid @RequestBody ConfirmSchoolEmailVerificationRequest request
    ) {
        return ApiResponse.success(200, "Student status verified",
                SchoolEmailVerificationResponse.from(
                        schoolEmailVerificationService.confirmCode(accountId, challengeId, request.code())));
    }

    @PostMapping("/school-email-verifications/activate")
    public ApiResponse<SchoolEmailVerificationResponse> activateSchoolEmailVerification(
            @Valid @RequestBody ActivateSchoolEmailVerificationRequest request
    ) {
        return ApiResponse.success(200, "Student status verified",
                SchoolEmailVerificationResponse.from(schoolEmailVerificationService.activate(request.token())));
    }

    public record SocialAccountRequest(
            @NotNull SocialLoginProvider provider,
            @NotBlank @Size(max = 120) String providerUserId,
            @Size(max = 150) String email,
            @Size(max = 500) String profileImageUrl
    ) {
    }

    public record AccountProfileRequest(
            AccountType userType,
            @NotBlank @Size(max = 50) String displayName,
            @Email @Size(max = 150) String email,
            Long schoolId,
            @Size(max = 30) String studentNumber,
            @NotNull ProfileGender gender,
            @NotBlank @Size(max = 20) String phoneNumber
    ) {
    }

    public record ProfileTypeRequest(
            @NotNull AccountType userType,
            @Size(max = 50) String displayName,
            @Email @Size(max = 150) String email,
            Long schoolId,
            @Size(max = 30) String studentNumber
    ) {
    }

    public record ProfileTypeResponse(
            AccountType userType,
            String displayName,
            String school,
            String studentNumber,
            UniversityVerificationStatus universityVerificationStatus,
            SchoolEmailChallengeResponse schoolEmailVerification
    ) {
        static ProfileTypeResponse from(
                AccountProfile profile,
                SchoolEmailVerificationService.ChallengeStarted schoolChallenge
        ) {
            return new ProfileTypeResponse(
                    profile.getAccount().getUserType(),
                    profile.getDisplayName(),
                    profile.getSchool() == null ? null : profile.getSchool().getName(),
                    profile.getStudentNumber(),
                    profile.getAccount().getUniversityVerificationStatus(),
                    SchoolEmailChallengeResponse.fromNullable(schoolChallenge)
            );
        }
    }

    public record StartPhoneVerificationRequest(@NotBlank @Size(max = 20) String phoneNumber) { }

    public record ConfirmPhoneVerificationRequest(
            @NotBlank @Pattern(regexp = "\\d{6}") String code
    ) { }

    public record PhoneChallengeResponse(
            String challengeId,
            long expiresInSeconds,
            int retryAfterSeconds
    ) { }

    public record PhoneVerificationResponse(
            String resolution,
            Long accountId,
            AccountStatus status,
            AccountType userType,
            String accessToken,
            String refreshToken
    ) {
        static PhoneVerificationResponse from(PhoneVerificationResult result) {
            return new PhoneVerificationResponse(result.resolution().name(), result.accountId(), result.status(),
                    result.userType(), result.accessToken(), result.refreshToken());
        }
    }

    public record AccountResponse(
            Long accountId,
            String accountCode,
            AccountStatus status,
            AccountType userType,
            UniversityVerificationStatus universityVerificationStatus,
            String accessToken
    ) {
        static AccountResponse from(Account account, String accessToken) {
            return new AccountResponse(
                    account.getId(),
                    account.getPublicCode(),
                    account.getStatus(),
                    account.getUserType(),
                    account.getUniversityVerificationStatus(),
                    accessToken
            );
        }
    }

    public record AccountProfileResponse(
            Long accountId,
            String accountCode,
            AccountType userType,
            UniversityVerificationStatus universityVerificationStatus,
            String displayName,
            String accessToken,
            String refreshToken,
            SchoolEmailChallengeResponse schoolEmailVerification
    ) {
        static AccountProfileResponse from(
                AccountProfile profile,
                String accessToken,
                String refreshToken,
                SchoolEmailVerificationService.ChallengeStarted schoolChallenge
        ) {
            return new AccountProfileResponse(
                    profile.getAccountId(),
                    profile.getAccount().getPublicCode(),
                    profile.getAccount().getUserType(),
                    profile.getAccount().getUniversityVerificationStatus(),
                    profile.getDisplayName(),
                    accessToken,
                    refreshToken,
                    SchoolEmailChallengeResponse.fromNullable(schoolChallenge)
            );
        }
    }

    public record ConfirmSchoolEmailVerificationRequest(
            @NotBlank @Pattern(regexp = "\\d{6}") String code
    ) { }

    public record StartSchoolEmailVerificationRequest(
            @Email @Size(max = 150) String email
    ) { }

    public record ActivateSchoolEmailVerificationRequest(
            @NotBlank @Size(max = 100) String token
    ) { }

    public record SchoolEmailChallengeResponse(
            String challengeId,
            String maskedEmail,
            long expiresInSeconds,
            int retryAfterSeconds,
            LocalDateTime expiresAt
    ) {
        static SchoolEmailChallengeResponse from(SchoolEmailVerificationService.ChallengeStarted started) {
            return new SchoolEmailChallengeResponse(started.challengeId(), started.maskedEmail(),
                    started.expiresInSeconds(), started.retryAfterSeconds(), started.expiresAt());
        }

        static SchoolEmailChallengeResponse fromNullable(
                SchoolEmailVerificationService.ChallengeStarted started
        ) {
            return started == null ? null : from(started);
        }
    }

    public record SchoolEmailVerificationResponse(
            Long accountId,
            String schoolName,
            String maskedEmail,
            UniversityVerificationStatus status,
            LocalDateTime verifiedAt
    ) {
        static SchoolEmailVerificationResponse from(SchoolEmailVerificationService.VerificationResult result) {
            return new SchoolEmailVerificationResponse(result.accountId(), result.schoolName(), result.maskedEmail(),
                    result.status(), result.verifiedAt());
        }
    }

    public record SchoolEmailVerificationStatusResponse(
            UniversityVerificationStatus status,
            boolean configured,
            String schoolName,
            String maskedEmail,
            String challengeId,
            LocalDateTime expiresAt
    ) {
        static SchoolEmailVerificationStatusResponse from(SchoolEmailVerificationService.VerificationStatus status) {
            return new SchoolEmailVerificationStatusResponse(status.status(), status.configured(),
                    status.schoolName(), status.maskedEmail(), status.challengeId(), status.expiresAt());
        }
    }
}
