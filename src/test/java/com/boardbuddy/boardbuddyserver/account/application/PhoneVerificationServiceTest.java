package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.*;
import com.boardbuddy.boardbuddyserver.account.infrastructure.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import java.time.LocalDateTime;
import java.security.SecureRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:phone-verification;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
        "boardbuddy.auth.jwt.secret=phone-verification-test-secret-minimum-32-chars"
})
@Import({PhoneVerificationService.class, FoundationJwtService.class, PhoneVerificationServiceTest.Config.class})
class PhoneVerificationServiceTest {
    @jakarta.annotation.Resource PhoneVerificationService service;
    @jakarta.annotation.Resource CapturingSender sender;
    @jakarta.annotation.Resource AccountRepository accounts;
    @jakarta.annotation.Resource SocialIdentityRepository socialIdentities;
    @jakarta.annotation.Resource VerifiedPhoneIdentityRepository phoneIdentities;
    @jakarta.annotation.Resource PhoneVerificationChallengeRepository challenges;
    @jakarta.annotation.Resource FoundationAuthProperties authProperties;

    @BeforeEach
    void resetRateLimits() {
        authProperties.getPhoneVerification().setMinRequestIntervalSeconds(60);
        authProperties.getPhoneVerification().setMaxRequestsPerDay(5);
    }

    @Test
    void generatedOtpHasSixDigitsFromExactlyFourDistinctDigits() {
        for (int i = 0; i < 100; i++) {
            String code = PhoneVerificationService.generateCode(new SecureRandom());
            assertThat(code).matches("\\d{6}");
            assertThat(code.chars().distinct().count()).isEqualTo(4);
        }
    }

    @Test
    void rejectsASecondCodeRequestWithinOneMinute() {
        Account account = account(SocialLoginProvider.KAKAO, "kakao-cooldown", AccountStatus.PENDING_PROFILE);
        service.start(account.getId(), "010-4567-8901");

        assertThatThrownBy(() -> service.start(account.getId(), "010-4567-8901"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("60 seconds");
    }

    @Test
    void rejectsMoreThanFiveCodeRequestsInRollingDay() {
        Account account = account(SocialLoginProvider.KAKAO, "kakao-daily-limit", AccountStatus.PENDING_PROFILE);
        authProperties.getPhoneVerification().setMinRequestIntervalSeconds(0);
        for (int request = 0; request < 5; request++) {
            service.start(account.getId(), "010-5678-9012");
        }

        assertThatThrownBy(() -> service.start(account.getId(), "010-5678-9012"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("5 requests per day");
    }

    @Test
    void verifiesAndStoresCanonicalPhoneNumber() {
        Account account = account(SocialLoginProvider.KAKAO, "kakao-new", AccountStatus.PENDING_PROFILE);

        PhoneVerificationService.ChallengeStarted started = service.start(account.getId(), "010-1234-5678");
        PhoneVerificationResult result = service.confirm(account.getId(), started.challengeId(), sender.lastCode);

        assertThat(result.resolution()).isEqualTo(PhoneVerificationResolution.VERIFIED);
        assertThat(phoneIdentities.findByAccountId(account.getId())).get()
                .extracting(VerifiedPhoneIdentity::getNormalizedPhoneNumber)
                .isEqualTo("+821012345678");
    }

    @Test
    void invalidAttemptsArePersisted() {
        Account account = account(SocialLoginProvider.KAKAO, "kakao-invalid", AccountStatus.PENDING_PROFILE);
        PhoneVerificationService.ChallengeStarted started = service.start(account.getId(), "010-2345-6789");

        assertThatThrownBy(() -> service.confirm(account.getId(), started.challengeId(), "000000"))
                .isInstanceOf(InvalidPhoneVerificationCodeException.class);
        assertThat(challenges.findById(started.challengeId())).get()
                .extracting(PhoneVerificationChallenge::getFailedAttempts)
                .isEqualTo(1);
    }

    @Test
    void matchingPhoneMovesSocialIdentityToExistingAccountAndDeletesEmptyPendingAccount() {
        Account existing = account(SocialLoginProvider.KAKAO, "kakao-existing", AccountStatus.ACTIVE);
        phoneIdentities.saveAndFlush(VerifiedPhoneIdentity.builder()
                .account(existing)
                .normalizedPhoneNumber("+821034567890")
                .verifiedAt(LocalDateTime.now())
                .build());
        Account pending = account(SocialLoginProvider.NAVER, "naver-new", AccountStatus.PENDING_PROFILE);

        PhoneVerificationService.ChallengeStarted started = service.start(pending.getId(), "010-3456-7890");
        PhoneVerificationResult result = service.confirm(pending.getId(), started.challengeId(), sender.lastCode);

        assertThat(result.resolution()).isEqualTo(PhoneVerificationResolution.LINKED_EXISTING_ACCOUNT);
        assertThat(result.accountId()).isEqualTo(existing.getId());
        assertThat(accounts.findById(pending.getId())).isEmpty();
        assertThat(socialIdentities.findByProviderAndProviderUserId(SocialLoginProvider.NAVER, "naver-new"))
                .get().extracting(identity -> identity.getAccount().getId()).isEqualTo(existing.getId());
    }

    private Account account(SocialLoginProvider provider, String providerId, AccountStatus status) {
        Account account = accounts.saveAndFlush(Account.builder().status(status).build());
        socialIdentities.saveAndFlush(SocialIdentity.builder()
                .account(account).provider(provider).providerUserId(providerId).build());
        return account;
    }

    @TestConfiguration
    @EnableConfigurationProperties(FoundationAuthProperties.class)
    static class Config {
        @Bean CapturingSender phoneVerificationSender() { return new CapturingSender(); }
    }

    static class CapturingSender implements PhoneVerificationSender {
        String lastCode;
        @Override public void sendVerificationCode(String phone, String code) { lastCode = code; }
    }
}
