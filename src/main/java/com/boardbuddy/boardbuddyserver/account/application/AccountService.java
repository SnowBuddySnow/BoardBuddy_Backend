package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository;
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
    private final VerifiedPhoneIdentityRepository verifiedPhoneIdentityRepository;
    private final FoundationAuthProperties authProperties;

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
        if (command.gender() == null) {
            throw new IllegalArgumentException("Gender is required");
        }
        if (userType == AccountType.KUSBF && (command.schoolId() == null || command.studentNumber() == null || command.studentNumber().isBlank())) {
            throw new IllegalArgumentException("KUSBF user requires school and student number");
        }
        if (userType == AccountType.GENERAL && (command.schoolId() != null
                || hasText(command.studentNumber()))) {
            throw new IllegalArgumentException("General user cannot register school information");
        }
        School school = command.schoolId() == null ? null : schoolRepository.findById(command.schoolId())
                .orElseThrow(() -> new IllegalArgumentException("School not found: " + command.schoolId()));
        String normalizedPhone = PhoneVerificationService.normalizeKoreanMobile(command.phoneNumber());
        // DEV PHONE BYPASS: local configuration may set required=false. Production forces this to true.
        // Remove this guard and keep the repository check body to restore unconditional verification.
        if (authProperties.getPhoneVerification().isRequired()) {
            verifiedPhoneIdentityRepository.findByAccountId(accountId)
                    .filter(identity -> identity.getNormalizedPhoneNumber().equals(normalizedPhone))
                    .orElseThrow(() -> new IllegalStateException("Phone number must be verified before profile completion"));
        }

        AccountProfile profile = AccountProfile.builder()
                .account(account)
                .displayName(command.displayName())
                .email(normalizeOptional(command.email()))
                .school(school)
                .studentNumber(normalizeOptional(command.studentNumber()))
                .gender(command.gender())
                .phoneNumber(normalizedPhone)
                .build();

        AccountProfile savedProfile = accountProfileRepository.save(profile);
        account.setUserType(userType);
        account.activate();
        return savedProfile;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private String normalizeOptional(String value) {
        return hasText(value) ? value.trim() : null;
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
