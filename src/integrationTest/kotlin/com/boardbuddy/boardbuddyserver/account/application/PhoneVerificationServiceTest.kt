package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.SignupPolicy
import com.boardbuddy.boardbuddyserver.account.infrastructure.SignupPolicyRepository
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.PhoneVerificationChallenge
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailVerificationChallenge
import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import jakarta.annotation.Resource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import java.security.SecureRandom
import java.time.LocalDateTime

@DataJpaTest(
    properties = [
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:phone-verification;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
        "boardbuddy.auth.jwt.secret=phone-verification-test-secret-minimum-32-chars"
    ]
)
@Import(com.boardbuddy.boardbuddyserver.common.config.ClockConfig::class, SignupPolicyService::class, SchoolManagementDeveloperAccess::class, PhoneVerificationService::class, FoundationJwtService::class, RefreshTokenService::class, com.boardbuddy.boardbuddyserver.account.infrastructure.AppleSignInStore::class, PhoneVerificationServiceTest.Config::class)
class PhoneVerificationServiceTest {

    @Resource lateinit var policyRepository: SignupPolicyRepository
    @Resource lateinit var service: PhoneVerificationService
    @Resource lateinit var sender: CapturingSender
    @Resource lateinit var accounts: AccountRepository
    @Resource lateinit var socialIdentities: SocialIdentityRepository
    @Resource lateinit var phoneIdentities: VerifiedPhoneIdentityRepository
    @Resource lateinit var challenges: PhoneVerificationChallengeRepository
    @Resource lateinit var schoolEmailChallenges: SchoolEmailVerificationChallengeRepository
    @Resource lateinit var schools: SchoolRepository
    @Resource lateinit var refreshTokenService: RefreshTokenService
    @Resource lateinit var authProperties: FoundationAuthProperties

    @BeforeEach
    fun resetRateLimits() {
        authProperties.phoneVerification.minRequestIntervalSeconds = 60
        authProperties.phoneVerification.maxRequestsPerDay = 5
    }

    @Test
    fun generatedOtpHasSixDigitsFromExactlyFourDistinctDigits() {
        for (i in 0 until 100) {
            val code = PhoneVerificationService.generateCode(SecureRandom())
            assertThat(code).matches("\\d{6}")
            assertThat(code.chars().distinct().count()).isEqualTo(4L)
        }
    }

    @Test
    fun rejectsASecondCodeRequestWithinOneMinute() {
        val account = account(SocialLoginProvider.KAKAO, "kakao-cooldown", AccountStatus.PENDING_PROFILE)
        service.start(account.id!!, "010-4567-8901")

        assertThatThrownBy { service.start(account.id!!, "010-4567-8901") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("60초 후에")
    }

    @Test
    fun rejectsMoreThanFiveCodeRequestsInRollingDay() {
        val account = account(SocialLoginProvider.KAKAO, "kakao-daily-limit", AccountStatus.PENDING_PROFILE)
        authProperties.phoneVerification.minRequestIntervalSeconds = 0
        for (request in 0 until 5) {
            service.start(account.id!!, "010-5678-9012")
        }

        assertThatThrownBy { service.start(account.id!!, "010-5678-9012") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("하루 5번까지")
    }

    @ParameterizedTest
    @ValueSource(strings = ["010", "070"])
    fun verifiesAndStoresCanonicalPhoneNumber(prefix: String) {
        policyRepository.saveAndFlush(SignupPolicy(phone070Enabled = true))
        val account = account(SocialLoginProvider.KAKAO, "kakao-new", AccountStatus.PENDING_PROFILE)

        val started = service.start(account.id!!, "$prefix-1234-5678")
        val result = service.confirm(account.id!!, started.challengeId, sender.lastCode)

        assertThat(result.resolution).isEqualTo(PhoneVerificationResolution.VERIFIED)
        assertThat(phoneIdentities.findByAccountId(account.id!!)).get()
            .extracting(VerifiedPhoneIdentity::normalizedPhoneNumber)
            .isEqualTo("+82${prefix.drop(1)}12345678")
    }

    @Test
    fun invalidAttemptsArePersisted() {
        val account = account(SocialLoginProvider.KAKAO, "kakao-invalid", AccountStatus.PENDING_PROFILE)
        val started = service.start(account.id!!, "010-2345-6789")

        assertThatThrownBy { service.confirm(account.id!!, started.challengeId, "000000") }
            .isInstanceOf(InvalidPhoneVerificationCodeException::class.java)
        assertThat(challenges.findById(started.challengeId)).get()
            .extracting(PhoneVerificationChallenge::failedAttempts)
            .isEqualTo(1)
    }

    @Test
    fun matchingPhoneMovesSocialIdentityToExistingAccountAndDeletesEmptyPendingAccount() {
        val existing = account(SocialLoginProvider.KAKAO, "kakao-existing", AccountStatus.ACTIVE)
        phoneIdentities.saveAndFlush(
            VerifiedPhoneIdentity(
                account = existing,
                normalizedPhoneNumber = "+821034567890",
                verifiedAt = LocalDateTime.now()
            )
        )
        val pending = account(SocialLoginProvider.NAVER, "naver-new", AccountStatus.PENDING_PROFILE)
        val pendingRefreshToken = refreshTokenService.issue(pending.id!!)
        val school = schools.saveAndFlush(School(name = "통합대학교"))
        schoolEmailChallenges.saveAndFlush(
            SchoolEmailVerificationChallenge(
                id = "school-challenge-pending-1",
                account = pending,
                school = school,
                email = "student@merge.ac.kr",
                codeHash = "0".repeat(64),
                tokenHash = "1".repeat(64),
                expiresAt = LocalDateTime.now().plusMinutes(15)
            )
        )

        val started = service.start(pending.id!!, "010-3456-7890")
        val result = service.confirm(pending.id!!, started.challengeId, sender.lastCode)

        assertThat(result.resolution).isEqualTo(PhoneVerificationResolution.LINKED_EXISTING_ACCOUNT)
        assertThat(result.accountId).isEqualTo(existing.id)
        assertThat(result.linkedProviders).containsExactly(SocialLoginProvider.KAKAO, SocialLoginProvider.NAVER)
        assertThat(accounts.findById(pending.id!!)).isEmpty
        assertThat(schoolEmailChallenges.findAllByAccountIdOrderByCreatedAtAsc(pending.id!!)).isEmpty()
        assertThatThrownBy { refreshTokenService.rotate(pendingRefreshToken) }
            .isInstanceOf(InvalidRefreshTokenException::class.java)
        assertThat(socialIdentities.findByProviderAndProviderUserId(SocialLoginProvider.NAVER, "naver-new"))
            .get().extracting { identity -> identity.account.id }.isEqualTo(existing.id)
        assertThat(socialIdentities.findByProviderAndProviderUserId(SocialLoginProvider.KAKAO, "kakao-existing"))
            .get().extracting { identity -> identity.account.id }.isEqualTo(existing.id)
        assertThat(phoneIdentities.count()).isEqualTo(1)
    }

    @Test
    fun matchingPhoneAlsoLinksNewKakaoLoginIntoExistingNaverAccount() {
        val existing = account(SocialLoginProvider.NAVER, "naver-existing", AccountStatus.ACTIVE)
        phoneIdentities.saveAndFlush(
            VerifiedPhoneIdentity(
                account = existing,
                normalizedPhoneNumber = "+821067890123",
                verifiedAt = LocalDateTime.now()
            )
        )
        val pending = account(SocialLoginProvider.KAKAO, "kakao-second", AccountStatus.PENDING_PROFILE)
        refreshTokenService.issue(pending.id!!)

        val started = service.start(pending.id!!, "010-6789-0123")
        val result = service.confirm(pending.id!!, started.challengeId, sender.lastCode)

        assertThat(result.resolution).isEqualTo(PhoneVerificationResolution.LINKED_EXISTING_ACCOUNT)
        assertThat(result.accountId).isEqualTo(existing.id)
        assertThat(result.linkedProviders).containsExactly(SocialLoginProvider.KAKAO, SocialLoginProvider.NAVER)
        assertThat(accounts.findById(pending.id!!)).isEmpty
        assertThat(socialIdentities.findAllByAccountId(existing.id!!)).hasSize(2)
    }

    @Test
    fun matchingPhoneMergesPendingSecondProviderIntoExistingPendingAccount() {
        val firstPending = account(SocialLoginProvider.KAKAO, "kakao-pending", AccountStatus.PENDING_PROFILE)
        phoneIdentities.saveAndFlush(
            VerifiedPhoneIdentity(
                account = firstPending,
                normalizedPhoneNumber = "+821078901234",
                verifiedAt = LocalDateTime.now()
            )
        )
        val secondPending = account(SocialLoginProvider.NAVER, "naver-pending", AccountStatus.PENDING_PROFILE)
        refreshTokenService.issue(secondPending.id!!)

        val started = service.start(secondPending.id!!, "010-7890-1234")
        val result = service.confirm(secondPending.id!!, started.challengeId, sender.lastCode)

        assertThat(result.resolution).isEqualTo(PhoneVerificationResolution.LINKED_EXISTING_ACCOUNT)
        assertThat(result.accountId).isEqualTo(firstPending.id)
        assertThat(result.status).isEqualTo(AccountStatus.PENDING_PROFILE)
        assertThat(result.linkedProviders).containsExactly(SocialLoginProvider.KAKAO, SocialLoginProvider.NAVER)
        assertThat(accounts.findById(secondPending.id!!)).isEmpty
    }

    private fun account(provider: SocialLoginProvider, providerId: String, status: AccountStatus): Account {
        val account = accounts.saveAndFlush(Account(status = status))
        socialIdentities.saveAndFlush(
            SocialIdentity(
                account = account,
                provider = provider,
                providerUserId = providerId
            )
        )
        return account
    }

    @TestConfiguration
    @EnableConfigurationProperties(FoundationAuthProperties::class)
    class Config {
        @Bean
        fun phoneVerificationSender(): CapturingSender {
            return CapturingSender()
        }
    }

    class CapturingSender : PhoneVerificationSender {
        var lastCode: String? = null
        override fun sendVerificationCode(normalizedPhoneNumber: String, code: String) {
            lastCode = code
        }
    }
}
