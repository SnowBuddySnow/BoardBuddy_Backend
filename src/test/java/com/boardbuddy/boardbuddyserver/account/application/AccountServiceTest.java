package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider;
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DataJpaTest(properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:account-service;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
        "boardbuddy.auth.phone-verification.required=true"
})
@Import({AccountService.class, AccountServiceTest.Config.class})
class AccountServiceTest {

    @org.springframework.boot.context.properties.EnableConfigurationProperties(FoundationAuthProperties.class)
    static class Config { }

    @jakarta.annotation.Resource
    private AccountService accountService;

    @jakarta.annotation.Resource
    private AccountRepository accountRepository;

    @jakarta.annotation.Resource
    private AccountProfileRepository accountProfileRepository;

    @jakarta.annotation.Resource
    private SchoolRepository schoolRepository;

    @jakarta.annotation.Resource
    private SocialIdentityRepository socialIdentityRepository;

    @jakarta.annotation.Resource
    private VerifiedPhoneIdentityRepository verifiedPhoneIdentityRepository;

    @jakarta.annotation.Resource
    private FoundationAuthProperties authProperties;

    @Test
    void registerOrFindSocialAccountIsIdempotentForProviderIdentity() {
        SocialAccountCommand command = new SocialAccountCommand(
                SocialLoginProvider.KAKAO,
                "kakao-123",
                "member@example.com",
                "https://example.com/profile.png"
        );

        Account first = accountService.registerOrFindSocialAccount(command);
        Account second = accountService.registerOrFindSocialAccount(command);

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(accountRepository.count()).isEqualTo(1);
        assertThat(socialIdentityRepository.count()).isEqualTo(1);
    }

    @Test
    void studentProfileStoresSchoolAndActivatesAccount() {
        Account account = accountService.registerOrFindSocialAccount(new SocialAccountCommand(
                SocialLoginProvider.NAVER,
                "naver-123",
                "member@example.com",
                null
        ));
        School school = schoolRepository.saveAndFlush(School.builder()
                .name("KAIST")
                .build());
        verifiedPhoneIdentityRepository.saveAndFlush(VerifiedPhoneIdentity.builder()
                .account(account)
                .normalizedPhoneNumber("+821000000000")
                .verifiedAt(LocalDateTime.now())
                .build());

        AccountProfile profile = accountService.completeProfile(
                account.getId(),
                new AccountProfileCommand(
                        AccountType.KUSBF,
                        "Jane",
                        "jane@example.com",
                        school.getId(),
                        "20260001",
                        ProfileGender.FEMALE,
                        "010-0000-0000"
                )
        );

        assertThat(profile.getAccountId()).isEqualTo(account.getId());
        assertThat(profile.getSchool().getId()).isEqualTo(school.getId());
        assertThat(profile.getStudentNumber()).isEqualTo("20260001");
        assertThat(profile.getEmail()).isEqualTo("jane@example.com");
        assertThat(accountProfileRepository.findById(account.getId())).isPresent();
        assertThat(accountRepository.findById(account.getId()))
                .get()
                .satisfies(saved -> {
                    assertThat(saved.getStatus()).isEqualTo(AccountStatus.ACTIVE);
                    assertThat(saved.getUserType()).isEqualTo(AccountType.KUSBF);
                });
    }

    @Test
    void completedProfileCannotBeSubmittedAgain() {
        Account account = accountService.registerOrFindSocialAccount(new SocialAccountCommand(
                SocialLoginProvider.KAKAO,
                "kakao-complete-once",
                null,
                null
        ));
        verifiedPhoneIdentityRepository.saveAndFlush(VerifiedPhoneIdentity.builder()
                .account(account)
                .normalizedPhoneNumber("+821055556666")
                .verifiedAt(LocalDateTime.now())
                .build());
        AccountProfileCommand command = new AccountProfileCommand(
                AccountType.REGULAR,
                "Complete Once",
                null,
                null,
                null,
                ProfileGender.MALE,
                "010-5555-6666"
        );

        accountService.completeProfile(account.getId(), command);

        assertThatThrownBy(() -> accountService.completeProfile(account.getId(), command))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already been completed");
    }

    @Test
    void studentProfileRejectsInactiveSchool() {
        Account account = accountService.registerOrFindSocialAccount(new SocialAccountCommand(
                SocialLoginProvider.KAKAO,
                "kakao-inactive-school",
                null,
                null
        ));
        School school = schoolRepository.saveAndFlush(School.builder()
                .name("Inactive University")
                .active(false)
                .build());
        verifiedPhoneIdentityRepository.saveAndFlush(VerifiedPhoneIdentity.builder()
                .account(account)
                .normalizedPhoneNumber("+821077778888")
                .verifiedAt(LocalDateTime.now())
                .build());

        assertThatThrownBy(() -> accountService.completeProfile(
                account.getId(),
                new AccountProfileCommand(
                        AccountType.KUSBF,
                        "Inactive Student",
                        "student@inactive.example",
                        school.getId(),
                        "20260002",
                        ProfileGender.FEMALE,
                        "010-7777-8888"
                )
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Active school not found");
    }

    @Test
    void studentProfileRequiresSchool() {
        Account account = accountService.registerOrFindSocialAccount(new SocialAccountCommand(
                SocialLoginProvider.NAVER,
                "naver-456",
                "member2@example.com",
                null
        ));

        assertThatThrownBy(() -> accountService.completeProfile(
                account.getId(),
                new AccountProfileCommand(
                        AccountType.KUSBF,
                        "Jane",
                        null,
                        null,
                        null,
                        ProfileGender.FEMALE,
                        "010-0000-0000"
                )
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Student profile requires a school");
    }

    @Test
    void studentProfileRequiresStudentId() {
        Account account = accountService.registerOrFindSocialAccount(new SocialAccountCommand(
                SocialLoginProvider.NAVER,
                "naver-student-no-number",
                null,
                null
        ));
        School school = schoolRepository.saveAndFlush(School.builder()
                .name("Yonsei University")
                .build());
        verifiedPhoneIdentityRepository.saveAndFlush(VerifiedPhoneIdentity.builder()
                .account(account)
                .normalizedPhoneNumber("+821033334444")
                .verifiedAt(LocalDateTime.now())
                .build());

        assertThatThrownBy(() -> accountService.completeProfile(
                account.getId(),
                new AccountProfileCommand(
                        AccountType.KUSBF,
                        "Student",
                        null,
                        school.getId(),
                        null,
                        ProfileGender.FEMALE,
                        "010-3333-4444"
                )
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("student ID");
    }

    @Test
    void staleGeneralAccountCanConfirmRegularProfileWithoutRecreatingProfile() {
        Account account = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .userType(AccountType.GENERAL)
                .build());
        School staleSchool = schoolRepository.saveAndFlush(School.builder()
                .name("Legacy School")
                .build());
        AccountProfile original = accountProfileRepository.saveAndFlush(AccountProfile.builder()
                .account(account)
                .displayName("Legacy General")
                .school(staleSchool)
                .studentNumber("legacy-number")
                .gender(ProfileGender.MALE)
                .build());

        AccountProfile confirmed = accountService.confirmProfileType(
                account.getId(),
                new ProfileTypeConfirmationCommand(AccountType.REGULAR, null, null, null, null)
        );

        assertThat(confirmed.getAccountId()).isEqualTo(original.getAccountId());
        assertThat(confirmed.getDisplayName()).isEqualTo("Legacy General");
        assertThat(confirmed.getSchool()).isNull();
        assertThat(confirmed.getStudentNumber()).isNull();
        assertThat(account.getUserType()).isEqualTo(AccountType.REGULAR);
    }

    @Test
    void staleGeneralAccountCanConfirmStudentProfile() {
        Account account = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .userType(AccountType.GENERAL)
                .build());
        AccountProfile profile = accountProfileRepository.saveAndFlush(AccountProfile.builder()
                .account(account)
                .displayName("Legacy Student")
                .gender(ProfileGender.FEMALE)
                .build());
        School school = schoolRepository.saveAndFlush(School.builder()
                .name("Confirmed School")
                .build());

        AccountProfile confirmed = accountService.confirmProfileType(
                account.getId(),
                new ProfileTypeConfirmationCommand(AccountType.KUSBF, "  Kim Student  ",
                        "student@confirmed.example", school.getId(), "20260002")
        );

        assertThat(confirmed.getAccountId()).isEqualTo(profile.getAccountId());
        assertThat(confirmed.getDisplayName()).isEqualTo("Kim Student");
        assertThat(confirmed.getSchool().getId()).isEqualTo(school.getId());
        assertThat(confirmed.getStudentNumber()).isEqualTo("20260002");
        assertThat(confirmed.getEmail()).isEqualTo("student@confirmed.example");
        assertThat(account.getUserType()).isEqualTo(AccountType.KUSBF);
    }

    @Test
    void staleGeneralAccountCannotConfirmStudentProfileWithoutRealName() {
        Account account = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .userType(AccountType.GENERAL)
                .build());
        accountProfileRepository.saveAndFlush(AccountProfile.builder()
                .account(account)
                .displayName("Legacy Nickname")
                .gender(ProfileGender.MALE)
                .build());
        School school = schoolRepository.saveAndFlush(School.builder()
                .name("Roster School")
                .build());

        assertThatThrownBy(() -> accountService.confirmProfileType(
                account.getId(),
                new ProfileTypeConfirmationCommand(AccountType.KUSBF, "  ", null, school.getId(), null)
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("real name");
    }

    @Test
    void staleGeneralAccountCannotConfirmStudentProfileWithoutStudentId() {
        Account account = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .userType(AccountType.GENERAL)
                .build());
        accountProfileRepository.saveAndFlush(AccountProfile.builder()
                .account(account)
                .displayName("Legacy Nickname")
                .gender(ProfileGender.MALE)
                .build());
        School school = schoolRepository.saveAndFlush(School.builder()
                .name("Student ID School")
                .build());

        assertThatThrownBy(() -> accountService.confirmProfileType(
                account.getId(),
                new ProfileTypeConfirmationCommand(AccountType.KUSBF, "Kim Student", null, school.getId(), "  ")
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("student ID");
    }

    @Test
    void confirmedProfileTypeCannotBeSubmittedAgain() {
        Account account = accountRepository.saveAndFlush(Account.builder()
                .status(AccountStatus.ACTIVE)
                .userType(AccountType.REGULAR)
                .build());
        accountProfileRepository.saveAndFlush(AccountProfile.builder()
                .account(account)
                .displayName("Confirmed")
                .gender(ProfileGender.MALE)
                .build());

        assertThatThrownBy(() -> accountService.confirmProfileType(
                account.getId(),
                new ProfileTypeConfirmationCommand(AccountType.REGULAR, null, null, null, null)
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("already been confirmed");
    }

    @Test
    void profileRequiresGender() {
        Account account = accountService.registerOrFindSocialAccount(new SocialAccountCommand(
                SocialLoginProvider.KAKAO,
                "kakao-no-gender",
                null,
                null
        ));

        assertThatThrownBy(() -> accountService.completeProfile(
                account.getId(),
                new AccountProfileCommand(
                        AccountType.GENERAL,
                        "Boarder",
                        null,
                        null,
                        null,
                        null,
                        "010-1111-2222"
                )
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Gender is required");
    }

    @Test
    void profileRequiresVerifiedPhoneNumber() {
        Account account = accountService.registerOrFindSocialAccount(new SocialAccountCommand(
                SocialLoginProvider.KAKAO,
                "kakao-unverified-phone",
                null,
                null
        ));

        assertThatThrownBy(() -> accountService.completeProfile(
                account.getId(),
                new AccountProfileCommand(
                        AccountType.GENERAL,
                        "Boarder",
                        null,
                        null,
                        null,
                        ProfileGender.MALE,
                        "010-2222-3333"
                )
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Phone number must be verified");
    }

    @Test
    void developmentPolicyCanSkipPhoneVerification() {
        Account account = accountService.registerOrFindSocialAccount(new SocialAccountCommand(
                SocialLoginProvider.KAKAO,
                "kakao-dev-phone-bypass",
                null,
                null
        ));

        authProperties.getPhoneVerification().setRequired(false);
        try {
            AccountProfile profile = accountService.completeProfile(
                    account.getId(),
                    new AccountProfileCommand(
                            AccountType.GENERAL,
                            "Dev Boarder",
                            null,
                            null,
                            null,
                            ProfileGender.MALE,
                            "010-4444-5555"
                    )
            );

            assertThat(verifiedPhoneIdentityRepository.findByAccountId(account.getId())).isEmpty();
            assertThat(profile.getAccount().getUserType()).isEqualTo(AccountType.REGULAR);
        } finally {
            authProperties.getPhoneVerification().setRequired(true);
        }
    }
}
