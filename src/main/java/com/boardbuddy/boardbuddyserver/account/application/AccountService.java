package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AccountService {

    private final AccountRepository accountRepository;
    private final SocialIdentityRepository socialIdentityRepository;
    private final AccountProfileRepository accountProfileRepository;
    private final SchoolRepository schoolRepository;

    @Transactional
    public Account registerOrFindSocialAccount(SocialAccountCommand command) {
        return socialIdentityRepository
                .findByProviderAndProviderUserId(command.provider(), command.providerUserId())
                .map(SocialIdentity::getAccount)
                .orElseGet(() -> createSocialAccount(command));
    }

    @Transactional
    public AccountProfile completeProfile(Long accountId, AccountProfileCommand command) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
        AccountType userType = command.userType() == null ? AccountType.GENERAL : command.userType();
        if (userType == AccountType.KUSBF && (command.schoolId() == null || command.studentNumber() == null || command.studentNumber().isBlank())) {
            throw new IllegalArgumentException("KUSBF user requires school and student number");
        }
        School school = command.schoolId() == null ? null : schoolRepository.findById(command.schoolId())
                .orElseThrow(() -> new IllegalArgumentException("School not found: " + command.schoolId()));

        AccountProfile profile = AccountProfile.builder()
                .account(account)
                .displayName(command.displayName())
                .birthDate(command.birthDate())
                .school(school)
                .studentNumber(command.studentNumber())
                .gender(command.gender())
                .phoneNumber(command.phoneNumber())
                .build();

        AccountProfile savedProfile = accountProfileRepository.save(profile);
        account.setUserType(userType);
        account.activate();
        return savedProfile;
    }

    private Account createSocialAccount(SocialAccountCommand command) {
        Account account = accountRepository.save(Account.builder().build());
        SocialIdentity identity = SocialIdentity.builder()
                .account(account)
                .provider(command.provider())
                .providerUserId(command.providerUserId())
                .email(command.email())
                .profileImageUrl(command.profileImageUrl())
                .build();
        socialIdentityRepository.save(identity);
        return account;
    }
}
