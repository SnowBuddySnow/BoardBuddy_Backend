package com.boardbuddies.boardbuddiesserver.service.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import com.boardbuddies.boardbuddiesserver.domain.foundation.AccountProfile;
import com.boardbuddies.boardbuddiesserver.domain.foundation.School;
import com.boardbuddies.boardbuddiesserver.domain.foundation.SocialIdentity;
import com.boardbuddies.boardbuddiesserver.repository.foundation.AccountProfileRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.AccountRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.SchoolRepository;
import com.boardbuddies.boardbuddiesserver.repository.foundation.SocialIdentityRepository;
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
