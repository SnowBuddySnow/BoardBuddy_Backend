package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailDomain;
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailDomainRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationChallengeRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationSender;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:school-email-verification;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
        "boardbuddy.auth.school-email-verification.proof-pepper=test-school-email-proof-pepper",
        "boardbuddy.auth.school-email-verification.frontend-base-url=https://boardbuddy.example"
})
@Import({SchoolEmailVerificationService.class, SchoolEmailVerificationServiceTest.Config.class})
class SchoolEmailVerificationServiceTest {
    @jakarta.annotation.Resource SchoolEmailVerificationService service;
    @jakarta.annotation.Resource CapturingSender sender;
    @jakarta.annotation.Resource AccountRepository accounts;
    @jakarta.annotation.Resource AccountProfileRepository profiles;
    @jakarta.annotation.Resource SchoolRepository schools;
    @jakarta.annotation.Resource SchoolEmailDomainRepository domains;
    @jakarta.annotation.Resource SchoolEmailVerificationChallengeRepository challenges;
    @jakarta.annotation.Resource FoundationAuthProperties properties;

    @BeforeEach
    void resetLimits() {
        properties.getSchoolEmailVerification().setMinRequestIntervalSeconds(0);
        properties.getSchoolEmailVerification().setMaxRequestsPerDay(5);
        sender.configured = true;
        sender.email = null;
        sender.code = null;
        sender.link = null;
    }

    @Test
    void optionalStartIsSkippedWhenEmailDeliveryIsNotConfigured() {
        Account account = student("student@university.ac.kr");
        sender.configured = false;

        assertThat(service.startIfConfigured(account.getId())).isEmpty();
        assertThat(challenges.count()).isZero();
        assertThat(service.status(account.getId()).deliveryAvailable()).isFalse();
        assertThat(accounts.findById(account.getId())).get()
                .extracting(Account::getUniversityVerificationStatus)
                .isEqualTo(UniversityVerificationStatus.NOT_VERIFIED);
    }

    @Test
    void emailContainsBothSixDigitCodeAndActivationLinkAndCodeVerifiesStudent() {
        Account account = student("student@university.ac.kr");

        SchoolEmailVerificationService.ChallengeStarted started = service.start(account.getId());

        assertThat(sender.code).matches("\\d{6}");
        assertThat(sender.link).startsWith("https://boardbuddy.example/?view=student_verification&token=");
        assertThat(sender.email).isEqualTo("student@university.ac.kr");
        assertThat(started.maskedEmail()).isEqualTo("st***@university.ac.kr");
        assertThat(accounts.findById(account.getId())).get()
                .extracting(Account::getUniversityVerificationStatus)
                .isEqualTo(UniversityVerificationStatus.PENDING);

        SchoolEmailVerificationService.VerificationResult result =
                service.confirmCode(account.getId(), started.challengeId(), sender.code);

        assertThat(result.status()).isEqualTo(UniversityVerificationStatus.VERIFIED);
        assertThat(accounts.findById(account.getId())).get()
                .extracting(Account::getUniversityVerificationStatus)
                .isEqualTo(UniversityVerificationStatus.VERIFIED);
    }

    @Test
    void activationTokenCanVerifyWithoutAnAuthenticatedAccountId() {
        Account account = student("student@university.ac.kr");
        service.start(account.getId());
        String token = sender.link.substring(sender.link.indexOf("token=") + 6);

        SchoolEmailVerificationService.VerificationResult result = service.activate(token);

        assertThat(result.accountId()).isEqualTo(account.getId());
        assertThat(result.status()).isEqualTo(UniversityVerificationStatus.VERIFIED);
    }

    @Test
    void rejectsAnEmailOutsideTheSelectedSchoolsConfiguredDomain() {
        Account account = student("student@another.ac.kr");

        assertThatThrownBy(() -> service.start(account.getId()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("does not match");
        assertThat(challenges.count()).isZero();
    }

    @Test
    void existingStudentCanReplaceCanonicalEmailBeforeRequestingVerification() {
        Account account = student("old@another.ac.kr");

        service.start(account.getId(), "new.student@university.ac.kr");

        assertThat(profiles.findById(account.getId())).get()
                .extracting(AccountProfile::getEmail)
                .isEqualTo("new.student@university.ac.kr");
        assertThat(sender.email).isEqualTo("new.student@university.ac.kr");
    }

    @Test
    void invalidCodeAttemptIsPersisted() {
        Account account = student("student@university.ac.kr");
        SchoolEmailVerificationService.ChallengeStarted started = service.start(account.getId());

        assertThatThrownBy(() -> service.confirmCode(account.getId(), started.challengeId(), "000000"))
                .isInstanceOf(InvalidSchoolEmailVerificationCodeException.class);

        assertThat(challenges.findById(started.challengeId())).get()
                .extracting(challenge -> challenge.getFailedAttempts())
                .isEqualTo(1);
    }

    private Account student(String email) {
        School school = schools.saveAndFlush(School.builder().name("Test University").build());
        domains.saveAndFlush(SchoolEmailDomain.builder().school(school).domain("university.ac.kr").build());
        Account account = accounts.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE).userType(AccountType.KUSBF).build());
        profiles.saveAndFlush(AccountProfile.builder()
                .account(account)
                .displayName("Student")
                .email(email)
                .school(school)
                .studentNumber("20260001")
                .gender(ProfileGender.FEMALE)
                .build());
        return account;
    }

    @TestConfiguration
    @EnableConfigurationProperties(FoundationAuthProperties.class)
    static class Config {
        @Bean CapturingSender schoolEmailVerificationSender() { return new CapturingSender(); }
    }

    static class CapturingSender implements SchoolEmailVerificationSender {
        boolean configured = true;
        String email;
        String code;
        String link;

        @Override
        public boolean isConfigured() {
            return configured;
        }

        @Override
        public void send(String email, String schoolName, String code, String activationLink, long expiresInSeconds) {
            this.email = email;
            this.code = code;
            this.link = activationLink;
        }
    }
}
