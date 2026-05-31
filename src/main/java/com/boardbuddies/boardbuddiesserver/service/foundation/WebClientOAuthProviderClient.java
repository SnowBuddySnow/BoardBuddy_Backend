package com.boardbuddies.boardbuddiesserver.service.foundation;

import com.boardbuddies.boardbuddiesserver.config.foundation.FoundationAuthProperties;
import com.boardbuddies.boardbuddiesserver.domain.foundation.SocialLoginProvider;
import com.boardbuddies.boardbuddiesserver.dto.auth.KakaoUserInfo;
import com.boardbuddies.boardbuddiesserver.dto.auth.NaverUserInfo;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

@Component
@RequiredArgsConstructor
public class WebClientOAuthProviderClient implements OAuthProviderClient {

    private final WebClient.Builder webClientBuilder;
    private final FoundationAuthProperties authProperties;

    @Override
    public OAuthProviderUserInfo fetchUserInfo(SocialLoginProvider provider, String accessToken) {
        return switch (provider) {
            case KAKAO -> fetchKakaoUserInfo(accessToken);
            case NAVER -> fetchNaverUserInfo(accessToken);
        };
    }

    private OAuthProviderUserInfo fetchKakaoUserInfo(String accessToken) {
        KakaoUserInfo userInfo = webClientBuilder.build()
                .get()
                .uri(authProperties.requireProvider(SocialLoginProvider.KAKAO).getUserInfoUri())
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .bodyToMono(KakaoUserInfo.class)
                .block();

        if (userInfo == null || userInfo.getSocialId() == null) {
            throw new IllegalStateException("Kakao user info response was invalid");
        }
        return new OAuthProviderUserInfo(
                SocialLoginProvider.KAKAO,
                userInfo.getSocialId(),
                userInfo.getEmail(),
                userInfo.getProfileImageUrl()
        );
    }

    private OAuthProviderUserInfo fetchNaverUserInfo(String accessToken) {
        NaverUserInfo userInfo = webClientBuilder.build()
                .get()
                .uri(authProperties.requireProvider(SocialLoginProvider.NAVER).getUserInfoUri())
                .header("Authorization", "Bearer " + accessToken)
                .retrieve()
                .bodyToMono(NaverUserInfo.class)
                .block();

        if (userInfo == null || !"00".equals(userInfo.getResultCode()) || userInfo.getSocialId() == null) {
            throw new IllegalStateException("Naver user info response was invalid");
        }
        return new OAuthProviderUserInfo(
                SocialLoginProvider.NAVER,
                userInfo.getSocialId(),
                userInfo.getEmail(),
                userInfo.getProfileImageUrl()
        );
    }
}
