package com.boardbuddy.boardbuddyserver.account.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserAdminService {

    private static final int DEFAULT_LIMIT = 25;
    private static final int MAX_LIMIT = 50;

    private final AccountRepository accountRepository;
    private final AccountProfileRepository profileRepository;
    private final SchoolManagementDeveloperAccess developerAccess;

    @Transactional(readOnly = true)
    public List<UserAdminSummary> search(Long developerAccountId, String query, Integer requestedLimit) {
        requireDeveloper(developerAccountId);

        String normalizedQuery = query == null ? "" : query.trim();
        int limit = requestedLimit == null ? DEFAULT_LIMIT : Math.max(1, Math.min(requestedLimit, MAX_LIMIT));
        LinkedHashMap<Long, Account> matches = new LinkedHashMap<>();

        parseAccountId(normalizedQuery)
                .flatMap(accountRepository::findById)
                .ifPresent(account -> matches.put(account.getId(), account));

        accountRepository.searchForAdministration(normalizedQuery, PageRequest.of(0, limit)).forEach(
                account -> matches.putIfAbsent(account.getId(), account)
        );

        List<Account> accounts = matches.values().stream().limit(limit).toList();
        Map<Long, AccountProfile> profiles = profileRepository.findByAccountIdIn(
                        accounts.stream().map(Account::getId).toList()
                ).stream()
                .collect(Collectors.toMap(AccountProfile::getAccountId, Function.identity()));

        return accounts.stream()
                .map(account -> UserAdminSummary.from(account, profiles.get(account.getId())))
                .toList();
    }

    @Transactional
    public UserAdminSummary updatePlatformAdmin(Long developerAccountId, Long targetAccountId, boolean platformAdmin) {
        requireDeveloper(developerAccountId);
        Account target = accountRepository.findById(targetAccountId)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
        if (platformAdmin && !target.isActive()) {
            throw new IllegalStateException("Only active accounts can be promoted to platform admin");
        }

        target.setPlatformAdmin(platformAdmin);
        AccountProfile profile = profileRepository.findByAccount(target).orElse(null);
        return UserAdminSummary.from(target, profile);
    }

    private void requireDeveloper(Long accountId) {
        if (!developerAccess.isDeveloper(accountId)) {
            throw new ForbiddenException("Developer access is required");
        }
    }

    private java.util.Optional<Long> parseAccountId(String value) {
        if (value.isBlank() || !value.chars().allMatch(Character::isDigit)) {
            return java.util.Optional.empty();
        }
        try {
            return java.util.Optional.of(Long.parseLong(value));
        } catch (NumberFormatException ignored) {
            return java.util.Optional.empty();
        }
    }

    public record UserAdminSummary(
            Long accountId,
            String userCode,
            String name,
            AccountStatus accountStatus,
            AccountType userType,
            UniversityVerificationStatus universityVerificationStatus,
            boolean platformAdmin,
            LocalDateTime createdAt
    ) {
        static UserAdminSummary from(Account account, AccountProfile profile) {
            return new UserAdminSummary(
                    account.getId(),
                    account.getPublicCode(),
                    profile == null ? "" : profile.getDisplayName(),
                    account.getStatus(),
                    account.getUserType(),
                    account.getUniversityVerificationStatus(),
                    account.isPlatformAdmin(),
                    account.getCreatedAt()
            );
        }
    }
}
