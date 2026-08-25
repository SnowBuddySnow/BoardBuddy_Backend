package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class AccountService {

    private final AccountRepository accountRepository;
    private final SocialIdentityRepository socialIdentityRepository;
    private final AccountProfileRepository accountProfileRepository;
    private final SchoolRepository schoolRepository;
    private final VerifiedPhoneIdentityRepository verifiedPhoneIdentityRepository;
    private final FoundationAuthProperties authProperties;
    private final PlatformTransactionManager transactionManager;

    public Account registerOrFindSocialAccount(SocialAccountCommand command) {
        Account existing = findSocialAccount(command);
        if (existing != null) return existing;

        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        try {
            return transaction.execute(status -> createSocialAccount(command));
        } catch (DataIntegrityViolationException ex) {
            // Another request may have created the same provider identity after our initial lookup.
            Account concurrentlyCreated = findSocialAccount(command);
            if (concurrentlyCreated != null) return concurrentlyCreated;
            throw ex;
        }
    }

    @Transactional
    public AccountProfile completeProfile(Long accountId, AccountProfileCommand command) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
        if (account.getStatus() != AccountStatus.PENDING_PROFILE
                || accountProfileRepository.existsById(accountId)) {
            throw new IllegalStateException("Account profile has already been completed");
        }
        if (command.gender() == null) {
            throw new IllegalArgumentException("Gender is required");
        }
        AccountType profileType = command.userType() == AccountType.KUSBF
                ? AccountType.KUSBF
                : AccountType.REGULAR;
        if (profileType == AccountType.KUSBF && command.schoolId() == null) {
            throw new IllegalArgumentException("Student profile requires a school");
        }
        if (profileType == AccountType.KUSBF && !hasText(command.studentNumber())) {
            throw new IllegalArgumentException("Student profile requires a student ID");
        }
        School school = profileType == AccountType.KUSBF
                ? schoolRepository.findByIdAndActiveTrue(command.schoolId())
                        .orElseThrow(() -> new IllegalArgumentException(
                                "Active school not found: " + command.schoolId()))
                : null;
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
                .studentNumber(profileType == AccountType.KUSBF ? command.studentNumber().trim() : null)
                .gender(command.gender())
                .build();

        AccountProfile savedProfile = accountProfileRepository.save(profile);
        // KUSBF is retained as the legacy storage value for a student profile.
        // It is profile metadata only; authorization remains crew-based.
        account.setUserType(profileType);
        account.clearUniversityVerification();
        account.activate();
        return savedProfile;
    }

    @Transactional
    public AccountProfile confirmProfileType(Long accountId, ProfileTypeConfirmationCommand command) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
        if (!account.isActive()) {
            throw new IllegalStateException("Only active accounts can confirm their profile type");
        }
        if (account.getUserType() != AccountType.GENERAL) {
            throw new IllegalStateException("Profile type has already been confirmed");
        }
        if (command.userType() != AccountType.REGULAR && command.userType() != AccountType.KUSBF) {
            throw new IllegalArgumentException("Profile type must be REGULAR or KUSBF");
        }

        AccountProfile profile = accountProfileRepository.findByAccount(account)
                .orElseThrow(() -> new IllegalStateException("Account profile not found"));
        School school = null;
        String studentNumber = null;
        if (command.userType() == AccountType.KUSBF) {
            if (!hasText(command.displayName())) {
                throw new IllegalArgumentException("Student profile requires a real name");
            }
            if (command.schoolId() == null) {
                throw new IllegalArgumentException("Student profile requires a school");
            }
            if (!hasText(command.studentNumber())) {
                throw new IllegalArgumentException("Student profile requires a student ID");
            }
            school = schoolRepository.findByIdAndActiveTrue(command.schoolId())
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Active school not found: " + command.schoolId()));
            studentNumber = command.studentNumber().trim();
        }

        if (command.userType() == AccountType.KUSBF) {
            profile.confirmStudentIdentity(command.displayName().trim(), school, studentNumber);
            if (hasText(command.email())) {
                profile.updateEmail(normalizeOptional(command.email()));
            }
        } else {
            profile.clearStudentIdentity();
        }
        account.setUserType(command.userType());
        account.clearUniversityVerification();
        return profile;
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
        // Flush inside this transaction so a unique-key race is caught by the caller.
        socialIdentityRepository.saveAndFlush(identity);
        return account;
    }

    private Account findSocialAccount(SocialAccountCommand command) {
        return socialIdentityRepository.findAccountByProviderAndProviderUserId(
                command.provider(), command.providerUserId()).orElse(null);
    }
}
