package com.boardbuddies.boardbuddiesserver.service.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import com.boardbuddies.boardbuddiesserver.domain.foundation.AccountProfile;
import com.boardbuddies.boardbuddiesserver.domain.foundation.AccountStatus;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ProfileGender;
import com.boardbuddies.boardbuddiesserver.domain.foundation.School;
import com.boardbuddies.boardbuddiesserver.domain.foundation.SocialLoginProvider;
import com.boardbuddies.boardbuddiesserver.repository.foundation.AccountProfileRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.AccountRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.SchoolRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.SocialIdentityRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:account-service;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1"
})
@Import(AccountService.class)
class AccountServiceTest {

    @jakarta.annotation.Resource
    private AccountService accountService;

    @jakarta.annotation.Resource
    private AccountRepository accountRepository;

    @jakarta.annotation.Resource
    private AccountProfileRepository accountProfileRepository;

    @jakarta.annotation.Resource
    private SocialIdentityRepository socialIdentityRepository;

    @jakarta.annotation.Resource
    private SchoolRepository schoolRepository;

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
    void completeProfileStoresProfileAndActivatesAccount() {
        Account account = accountService.registerOrFindSocialAccount(new SocialAccountCommand(
                SocialLoginProvider.NAVER,
                "naver-123",
                "member@example.com",
                null
        ));
        School school = schoolRepository.saveAndFlush(School.builder()
                .name("KAIST")
                .build());

        AccountProfile profile = accountService.completeProfile(
                account.getId(),
                new AccountProfileCommand(
                        "Jane",
                        LocalDate.of(2000, 1, 1),
                        school.getId(),
                        "20260001",
                        ProfileGender.FEMALE,
                        "010-0000-0000"
                )
        );

        assertThat(profile.getAccountId()).isEqualTo(account.getId());
        assertThat(profile.getSchool().getId()).isEqualTo(school.getId());
        assertThat(accountProfileRepository.findById(account.getId())).isPresent();
        assertThat(accountRepository.findById(account.getId()))
                .get()
                .extracting(Account::getStatus)
                .isEqualTo(AccountStatus.ACTIVE);
    }
}
