package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties;
import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity;
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderClient;
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderUserInfo;
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthLoginResult;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.util.EnumMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:oauth-account-service;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
        "boardbuddy.auth.jwt.secret=oauth-account-service-test-secret-minimum-32-chars"
})
@Import({
        OAuthAccountService.class,
        AccountService.class,
        FoundationJwtService.class,
        OAuthAccountServiceTest.OAuthAccountServiceTestConfig.class
})
class OAuthAccountServiceTest {

    @jakarta.annotation.Resource
    private OAuthAccountService oauthAccountService;

    @jakarta.annotation.Resource
    private AccountRepository accountRepository;

    @jakarta.annotation.Resource
    private SocialIdentityRepository socialIdentityRepository;

    @Test
    void firstOAuthLoginCreatesAccountAndSocialIdentity() {
        OAuthLoginResult result = oauthAccountService.login(SocialLoginProvider.KAKAO, "kakao-token-1");

        assertThat(result.accountId()).isNotNull();
        assertThat(result.accessToken()).isNotBlank();
        assertThat(accountRepository.findById(result.accountId())).isPresent();
        SocialIdentity identity = socialIdentityRepository
                .findByProviderAndProviderUserId(SocialLoginProvider.KAKAO, "provider-user-1")
                .orElseThrow();
        assertThat(identity.getAccount().getId()).isEqualTo(result.accountId());
    }

    @Test
    void repeatedOAuthLoginReturnsSameAccount() {
        OAuthLoginResult first = oauthAccountService.login(SocialLoginProvider.KAKAO, "kakao-token-1");
        OAuthLoginResult second = oauthAccountService.login(SocialLoginProvider.KAKAO, "kakao-token-1");

        assertThat(second.accountId()).isEqualTo(first.accountId());
        assertThat(accountRepository.count()).isEqualTo(1);
        assertThat(socialIdentityRepository.count()).isEqualTo(1);
    }

    @Test
    void sameProviderUserIdCanExistIndependentlyAcrossDifferentProviders() {
        OAuthLoginResult kakao = oauthAccountService.login(SocialLoginProvider.KAKAO, "shared-provider-id");
        OAuthLoginResult naver = oauthAccountService.login(SocialLoginProvider.NAVER, "shared-provider-id");

        assertThat(naver.accountId()).isNotEqualTo(kakao.accountId());
        assertThat(accountRepository.count()).isEqualTo(2);
        assertThat(socialIdentityRepository.count()).isEqualTo(2);
    }

    @TestConfiguration
    @EnableConfigurationProperties(FoundationAuthProperties.class)
    static class OAuthAccountServiceTestConfig {

        @Bean
        OAuthProviderClient oauthProviderClient() {
            return new FakeOAuthProviderClient();
        }
    }

    static class FakeOAuthProviderClient implements OAuthProviderClient {

        private final Map<SocialLoginProvider, Map<String, OAuthProviderUserInfo>> responses =
                new EnumMap<>(SocialLoginProvider.class);

        FakeOAuthProviderClient() {
            responses.put(SocialLoginProvider.KAKAO, Map.of(
                    "kakao-token-1", new OAuthProviderUserInfo(
                            SocialLoginProvider.KAKAO,
                            "provider-user-1",
                            "kakao@example.com",
                            "https://example.com/kakao.png"
                    ),
                    "shared-provider-id", new OAuthProviderUserInfo(
                            SocialLoginProvider.KAKAO,
                            "shared-provider-id",
                            "shared-kakao@example.com",
                            null
                    )
            ));
            responses.put(SocialLoginProvider.NAVER, Map.of(
                    "shared-provider-id", new OAuthProviderUserInfo(
                            SocialLoginProvider.NAVER,
                            "shared-provider-id",
                            "shared-naver@example.com",
                            null
                    )
            ));
        }

        @Override
        public OAuthProviderUserInfo fetchUserInfo(SocialLoginProvider provider, String accessToken) {
            return responses.get(provider).get(accessToken);
        }
    }
}
