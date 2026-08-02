package com.boardbuddy.boardbuddyserver.account.ui;

import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.account.application.OAuthAccountService;
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthLoginResult;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.domain.Account;

import java.util.Locale;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthApiController {

    private final OAuthAccountService oauthAccountService;
    private final FoundationJwtService jwtService;
    private final AccountRepository accountRepository;

    @PostMapping("/social/{provider}")
    public ResponseEntity<ApiResponse<OAuthLoginResponse>> loginWithProvider(
            @PathVariable String provider,
            @RequestHeader("Authorization") String authorization
    ) {
        OAuthLoginResult result = oauthAccountService.login(parseProvider(provider), extractBearerToken(authorization));
        String accountCode = accountRepository.findById(result.accountId())
                .orElseThrow(() -> new IllegalArgumentException("Authenticated account not found"))
                .getPublicCode();

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "OAuth login resolved", OAuthLoginResponse.from(result, accountCode)));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<TokenPairResponse>> refresh(
            @RequestHeader("Authorization") String authorization
    ) {
        String refreshToken = extractBearerToken(authorization);
        if (!jwtService.isRefreshToken(refreshToken)) {
            throw new IllegalArgumentException("Refresh token is required");
        }
        Long accountId = jwtService.getAccountId(refreshToken);
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Authenticated account not found"));
        if (account.getStatus() == AccountStatus.DELETED || account.getStatus() == AccountStatus.SUSPENDED) {
            throw new IllegalArgumentException("Authenticated account not found");
        }
        return ResponseEntity.ok(ApiResponse.success(200, "Tokens refreshed", new TokenPairResponse(
                jwtService.generateAccessToken(accountId),
                jwtService.generateRefreshToken(accountId)
        )));
    }

    private SocialLoginProvider parseProvider(String provider) {
        try {
            return SocialLoginProvider.valueOf(provider.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Unsupported OAuth provider: " + provider);
        }
    }

    private String extractBearerToken(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw new IllegalArgumentException("Bearer provider access token is required");
        }
        return authorization.substring(7);
    }

    public record OAuthLoginResponse(
            Long accountId,
            String accountCode,
            AccountStatus status,
            AccountType userType,
            UniversityVerificationStatus universityVerificationStatus,
            SocialLoginProvider provider,
            String accessToken,
            String refreshToken
    ) {
        static OAuthLoginResponse from(OAuthLoginResult result, String accountCode) {
            return new OAuthLoginResponse(
                    result.accountId(),
                    accountCode,
                    result.status(),
                    result.userType(),
                    result.universityVerificationStatus(),
                    result.provider(),
                    result.accessToken(),
                    result.refreshToken()
            );
        }
    }

    public record TokenPairResponse(String accessToken, String refreshToken) { }
}
