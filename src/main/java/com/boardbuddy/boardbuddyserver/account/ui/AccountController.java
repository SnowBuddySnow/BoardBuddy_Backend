package com.boardbuddy.boardbuddyserver.account.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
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
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/accounts")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;
    private final FoundationJwtService jwtService;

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
                request.schoolEmail(),
                request.gender(),
                request.phoneNumber()
        ));

        return ResponseEntity.ok(ApiResponse.success(200, "Profile completed", AccountProfileResponse.from(profile)));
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
            @Email @Size(max = 150) String schoolEmail,
            @NotNull ProfileGender gender,
            @Size(max = 20) String phoneNumber
    ) {
    }

    public record AccountResponse(
            Long accountId,
            AccountStatus status,
            AccountType userType,
            UniversityVerificationStatus universityVerificationStatus,
            String accessToken
    ) {
        static AccountResponse from(Account account, String accessToken) {
            return new AccountResponse(
                    account.getId(),
                    account.getStatus(),
                    account.getUserType(),
                    account.getUniversityVerificationStatus(),
                    accessToken
            );
        }
    }

    public record AccountProfileResponse(
            Long accountId,
            AccountType userType,
            UniversityVerificationStatus universityVerificationStatus,
            String displayName
    ) {
        static AccountProfileResponse from(AccountProfile profile) {
            return new AccountProfileResponse(
                    profile.getAccountId(),
                    profile.getAccount().getUserType(),
                    profile.getAccount().getUniversityVerificationStatus(),
                    profile.getDisplayName()
            );
        }
    }
}
