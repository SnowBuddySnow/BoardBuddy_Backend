package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.EnumMap;
import java.util.Map;

@Getter
@Setter
@ConfigurationProperties(prefix = "boardbuddy.auth")
public class FoundationAuthProperties {

    private Jwt jwt = new Jwt();
    private PhoneVerification phoneVerification = new PhoneVerification();
    private SchoolEmailVerification schoolEmailVerification = new SchoolEmailVerification();
    private Map<SocialLoginProvider, OAuthProvider> oauth = new EnumMap<>(SocialLoginProvider.class);

    public OAuthProvider requireProvider(SocialLoginProvider provider) {
        OAuthProvider properties = oauth.get(provider);
        if (properties == null) {
            throw new IllegalStateException("OAuth provider is not configured: " + provider);
        }
        return properties;
    }

    @Getter
    @Setter
    public static class Jwt {
        private String secret;
        private long accessTokenExpiration = 3_600_000L;
        private long refreshTokenExpiration = 604_800_000L;
    }

    @Getter
    @Setter
    public static class OAuthProvider {
        private String clientId;
        private String clientSecret;
        private String redirectUri;
        private String tokenUri;
        private String userInfoUri;
    }

    @Getter
    @Setter
    public static class PhoneVerification {
        private boolean required = true;
        private String codePepper = "boardbuddy-development-only-phone-verification-pepper";
        private long codeTtlSeconds = 300;
        private int maxAttempts = 5;
        private int minRequestIntervalSeconds = 60;
        private int maxRequestsPerDay = 5;
        private Solapi solapi = new Solapi();
    }

    @Getter
    @Setter
    public static class Solapi {
        private boolean enabled;
        private String apiKey;
        private String apiSecret;
        private String senderNumber;
        private String apiBaseUrl = "https://api.solapi.com";
        private int connectTimeoutSeconds = 3;
        private int readTimeoutSeconds = 8;
    }

    @Getter
    @Setter
    public static class SchoolEmailVerification {
        private String proofPepper = "boardbuddy-development-only-school-email-proof-pepper";
        private long proofTtlSeconds = 900;
        private int maxAttempts = 5;
        private int minRequestIntervalSeconds = 60;
        private int maxRequestsPerDay = 5;
        private String frontendBaseUrl = "http://localhost:5173";
        private Smtp smtp = new Smtp();
    }

    @Getter
    @Setter
    public static class Smtp {
        private boolean enabled;
        private String fromAddress = "no-reply@boardbuddy.app";
    }
}
