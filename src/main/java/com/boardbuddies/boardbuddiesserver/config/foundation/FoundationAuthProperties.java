package com.boardbuddies.boardbuddiesserver.config.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.SocialLoginProvider;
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
}
