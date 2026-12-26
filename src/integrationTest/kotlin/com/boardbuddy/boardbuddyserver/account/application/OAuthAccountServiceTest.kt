package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthLoginResult
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderClient
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderUserInfo
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import jakarta.annotation.Resource
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.util.EnumMap

@DataJpaTest(
    properties = [
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:oauth-account-service;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
        "boardbuddy.auth.jwt.secret=oauth-account-service-test-secret-minimum-32-chars"
    ]
)
@Import(
    OAuthAccountServiceTest.ClockConfig::class,
    OAuthAccountService::class,
    AccountService::class,
    PhoneSharingConsentService::class,
    SignupPolicyService::class,
    SchoolManagementDeveloperAccess::class,
    FoundationJwtService::class, RefreshTokenService::class,
    OAuthAccountServiceTest.OAuthAccountServiceTestConfig::class
)
class OAuthAccountServiceTest {

    class ClockConfig {
        @org.springframework.context.annotation.Bean
        fun clock(): java.time.Clock = java.time.Clock.systemDefaultZone()
    }

    @Resource
    private lateinit var oauthAccountService: OAuthAccountService

    @Resource
    private lateinit var accountRepository: AccountRepository

    @Resource
    private lateinit var accountProfileRepository: AccountProfileRepository

    @Resource
    private lateinit var socialIdentityRepository: SocialIdentityRepository

    @MockitoBean
    private lateinit var accountDeletionService: AccountDeletionService

    // Apple sign-in has its own integration test; these collaborators are not used here.
    @MockitoBean
    private lateinit var appleVerifier: com.boardbuddy.boardbuddyserver.account.infrastructure.AppleIdentityTokenVerifier

    @MockitoBean
    private lateinit var appleNonces: AppleSignInNonceService

    @MockitoBean
    private lateinit var appleTokens: AppleSignInTokenService

    @MockitoBean
    private lateinit var featureFlags: com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags

    @Test
    fun firstOAuthLoginCreatesAccountAndSocialIdentity() {
        val result = oauthAccountService.login(SocialLoginProvider.KAKAO, "kakao-token-1")

        assertThat(result.accountId).isNotNull
        assertThat(result.signupPrefill?.name).isEqualTo("가상 이름")
        assertThat(result.signupPrefill?.phoneNumber).isEqualTo("+82 10-0000-0000")
        assertThat(result.accessToken).isNotBlank
        assertThat(accountRepository.findById(result.accountId!!)).isPresent
        val identity = socialIdentityRepository
            .findByProviderAndProviderUserId(SocialLoginProvider.KAKAO, "provider-user-1")
            .orElseThrow()
        assertThat(identity.account.id).isEqualTo(result.accountId)
    }

    @Test
    fun repeatedOAuthLoginReturnsSameAccount() {
        val first = oauthAccountService.login(SocialLoginProvider.KAKAO, "kakao-token-1")
        val second = oauthAccountService.login(SocialLoginProvider.KAKAO, "kakao-token-1")

        assertThat(second.accountId).isEqualTo(first.accountId)
        assertThat(accountRepository.count()).isEqualTo(1)
        assertThat(socialIdentityRepository.count()).isEqualTo(1)
    }

    @Test
    fun verifiedOAuthLoginReplacesLegacySoftDeletedAccount() {
        val first = oauthAccountService.login(SocialLoginProvider.KAKAO, "kakao-token-1")
        val deleted = accountRepository.findById(first.accountId!!).orElseThrow()
        accountProfileRepository.save(
            AccountProfile(
                account = deleted,
                displayName = "Recovered user",
                gender = ProfileGender.FEMALE
            )
        )
        deleted.activate()
        deleted.delete()
        accountRepository.saveAndFlush(deleted)
        doAnswer {
            socialIdentityRepository.deleteAllByAccountId(deleted.id!!)
            socialIdentityRepository.flush()
            accountProfileRepository.deleteById(deleted.id!!)
            accountProfileRepository.flush()
        }.whenever(accountDeletionService).eraseLegacyDeletedAccount(deleted.id!!)

        val replacement = oauthAccountService.login(SocialLoginProvider.KAKAO, "kakao-token-1")

        assertThat(replacement.accountId).isNotEqualTo(first.accountId)
        assertThat(replacement.status).isEqualTo(AccountStatus.PENDING_PROFILE)
        assertThat(accountRepository.count()).isEqualTo(2)
        assertThat(socialIdentityRepository.count()).isEqualTo(1)
        verify(accountDeletionService).eraseLegacyDeletedAccount(deleted.id!!)
    }

    @Test
    fun sameProviderUserIdCanExistIndependentlyAcrossDifferentProviders() {
        val kakao = oauthAccountService.login(SocialLoginProvider.KAKAO, "shared-provider-id")
        val naver = oauthAccountService.login(SocialLoginProvider.NAVER, "shared-provider-id")

        assertThat(naver.accountId).isNotEqualTo(kakao.accountId)
        assertThat(accountRepository.count()).isEqualTo(2)
        assertThat(socialIdentityRepository.count()).isEqualTo(2)
    }

    @Test
    fun activeAccountDoesNotReturnSignupHints() {
        val first = oauthAccountService.login(SocialLoginProvider.KAKAO, "kakao-token-1")
        val account = accountRepository.findById(first.accountId!!).orElseThrow()
        account.activate()
        accountRepository.saveAndFlush(account)
        assertThat(oauthAccountService.login(SocialLoginProvider.KAKAO, "kakao-token-1").signupPrefill).isNull()
    }

    @Test
    fun naverAuthorizationCodeLoginCreatesAndReusesAccountWithPrefillForPendingOnly() {
        val first = oauthAccountService.loginWithAuthorizationCode(
            SocialLoginProvider.NAVER,
            "naver-auth-code-1",
            "naver-state-1"
        )

        assertThat(first.provider).isEqualTo(SocialLoginProvider.NAVER)
        assertThat(first.status).isEqualTo(AccountStatus.PENDING_PROFILE)
        assertThat(first.signupPrefill?.name).isEqualTo("네이버 실명")
        assertThat(first.signupPrefill?.phoneNumber).isEqualTo("+821011112222")
        assertThat(first.signupPrefill?.gender).isEqualTo(ProfileGender.MALE)

        val account = accountRepository.findById(first.accountId!!).orElseThrow()
        account.activate()
        accountRepository.saveAndFlush(account)

        val second = oauthAccountService.loginWithAuthorizationCode(
            SocialLoginProvider.NAVER,
            "naver-auth-code-1",
            "naver-state-1"
        )
        assertThat(second.accountId).isEqualTo(first.accountId)
        assertThat(second.signupPrefill).isNull()
        assertThat(socialIdentityRepository.findByProviderAndProviderUserId(SocialLoginProvider.NAVER, "naver-user-1")).isPresent
    }

    @TestConfiguration
    @EnableConfigurationProperties(FoundationAuthProperties::class)
    class OAuthAccountServiceTestConfig {

        @Bean
        fun oauthProviderClient(): OAuthProviderClient {
            return FakeOAuthProviderClient()
        }
    }

    class FakeOAuthProviderClient : OAuthProviderClient {

        private val responses: MutableMap<SocialLoginProvider, Map<String, OAuthProviderUserInfo>> =
            EnumMap(SocialLoginProvider::class.java)

        init {
            responses[SocialLoginProvider.KAKAO] = mapOf(
                "kakao-token-1" to OAuthProviderUserInfo(
                    SocialLoginProvider.KAKAO,
                    "provider-user-1",
                    "kakao@example.com",
                    "https://example.com/kakao.png",
                    com.boardbuddy.boardbuddyserver.account.infrastructure.SignupPrefill("가상 이름", "+82 10-0000-0000")
                ),
                "shared-provider-id" to OAuthProviderUserInfo(
                    SocialLoginProvider.KAKAO,
                    "shared-provider-id",
                    "shared-kakao@example.com",
                    null
                )
            )
            responses[SocialLoginProvider.NAVER] = mapOf(
                "shared-provider-id" to OAuthProviderUserInfo(
                    SocialLoginProvider.NAVER,
                    "shared-provider-id",
                    "shared-naver@example.com",
                    null
                ),
                "naver-exchanged-token-1" to OAuthProviderUserInfo(
                    SocialLoginProvider.NAVER,
                    "naver-user-1",
                    "naver@example.com",
                    "https://example.com/naver.png",
                    com.boardbuddy.boardbuddyserver.account.infrastructure.SignupPrefill(
                        "네이버 실명",
                        "+821011112222",
                        ProfileGender.MALE
                    )
                )
            )
        }

        override fun exchangeAuthorizationCode(
            provider: SocialLoginProvider,
            code: String,
            state: String?,
            redirectUri: String?
        ): String {
            if (provider == SocialLoginProvider.NAVER && code == "naver-auth-code-1" && state == "naver-state-1") {
                return "naver-exchanged-token-1"
            }
            throw IllegalStateException("Unexpected authorization code")
        }

        override fun fetchUserInfo(provider: SocialLoginProvider, accessToken: String): OAuthProviderUserInfo {
            return responses[provider]!![accessToken]!!
        }
    }
}
