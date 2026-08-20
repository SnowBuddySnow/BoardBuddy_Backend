package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
@Profile("prod")
@RequiredArgsConstructor
public class ProdSecretsValidator implements ApplicationRunner {

    private final FoundationAuthProperties authProperties;

    @Override
    public void run(ApplicationArguments args) {
        requireSecret("JWT_SECRET", authProperties.getJwt().getSecret());
        requireSecret("PHONE_VERIFICATION_CODE_PEPPER", authProperties.getPhoneVerification().getCodePepper());
        requireSecret("SCHOOL_EMAIL_VERIFICATION_PROOF_PEPPER",
                authProperties.getSchoolEmailVerification().getProofPepper());
        for (SocialLoginProvider provider : SocialLoginProvider.values()) {
            FoundationAuthProperties.OAuthProvider oauth = authProperties.requireProvider(provider);
            requireSecret(provider.name() + "_CLIENT_ID", oauth.getClientId());
            if (provider == SocialLoginProvider.NAVER) {
                requireSecret(provider.name() + "_CLIENT_SECRET", oauth.getClientSecret());
            }
            requireValue(provider.name() + "_REDIRECT_URI", oauth.getRedirectUri());
            requireValue(provider.name() + "_TOKEN_URI", oauth.getTokenUri());
            requireValue(provider.name() + "_USER_INFO_URI", oauth.getUserInfoUri());
        }
    }

    private void requireSecret(String name, String value) {
        requireValue(name, value);
        String normalized = value.toLowerCase();
        if (normalized.contains("change-this")
                || normalized.contains("placeholder")
                || normalized.contains("your-")
                || normalized.contains("development-only")) {
            throw new IllegalStateException(name + " must not use a placeholder value in prod");
        }
    }

    private void requireValue(String name, String value) {
        if (!StringUtils.hasText(value)) {
            throw new IllegalStateException(name + " must be configured in prod");
        }
    }
}
