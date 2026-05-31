package com.boardbuddies.boardbuddiesserver.api.foundation;

import com.boardbuddies.boardbuddiesserver.config.foundation.CurrentAccount;
import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import com.boardbuddies.boardbuddiesserver.domain.foundation.AccountProfile;
import com.boardbuddies.boardbuddiesserver.domain.foundation.AccountStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ProfileGender;
import com.boardbuddies.boardbuddiesserver.domain.foundation.SocialLoginProvider;
import com.boardbuddies.boardbuddiesserver.dto.common.ApiResponse;
import com.boardbuddies.boardbuddiesserver.service.foundation.AccountProfileCommand;
import com.boardbuddies.boardbuddiesserver.service.foundation.AccountService;
import com.boardbuddies.boardbuddiesserver.service.foundation.FoundationJwtService;
import com.boardbuddies.boardbuddiesserver.service.foundation.SocialAccountCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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

import java.time.LocalDate;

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
                request.displayName(),
                request.birthDate(),
                request.schoolId(),
                request.studentNumber(),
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
            @NotBlank @Size(max = 50) String displayName,
            LocalDate birthDate,
            Long schoolId,
            @Size(max = 30) String studentNumber,
            ProfileGender gender,
            @Size(max = 20) String phoneNumber
    ) {
    }

    public record AccountResponse(
            Long accountId,
            AccountStatus status,
            String accessToken
    ) {
        static AccountResponse from(Account account, String accessToken) {
            return new AccountResponse(account.getId(), account.getStatus(), accessToken);
        }
    }

    public record AccountProfileResponse(
            Long accountId,
            String displayName
    ) {
        static AccountProfileResponse from(AccountProfile profile) {
            return new AccountProfileResponse(profile.getAccountId(), profile.getDisplayName());
        }
    }
}
