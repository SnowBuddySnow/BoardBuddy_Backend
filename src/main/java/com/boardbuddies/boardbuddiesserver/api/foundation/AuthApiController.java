package com.boardbuddies.boardbuddiesserver.api.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.AccountStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.SocialLoginProvider;
import com.boardbuddies.boardbuddiesserver.dto.common.ApiResponse;
import com.boardbuddies.boardbuddiesserver.service.foundation.OAuthAccountService;
import com.boardbuddies.boardbuddiesserver.service.foundation.OAuthLoginResult;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Locale;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthApiController {

    private final OAuthAccountService oauthAccountService;

    @PostMapping("/social/{provider}")
    public ResponseEntity<ApiResponse<OAuthLoginResponse>> loginWithProvider(
            @PathVariable String provider,
            @RequestHeader("Authorization") String authorization
    ) {
        OAuthLoginResult result = oauthAccountService.login(parseProvider(provider), extractBearerToken(authorization));

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "OAuth login resolved", OAuthLoginResponse.from(result)));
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
            AccountStatus status,
            SocialLoginProvider provider,
            String accessToken
    ) {
        static OAuthLoginResponse from(OAuthLoginResult result) {
            return new OAuthLoginResponse(
                    result.accountId(),
                    result.status(),
                    result.provider(),
                    result.accessToken()
            );
        }
    }
}
