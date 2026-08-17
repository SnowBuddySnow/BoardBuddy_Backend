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
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserAdminService {

    private static final int DEFAULT_LIMIT = 25;
    private static final int MAX_LIMIT = 50;

    private final AccountRepository accountRepository;
    private final AccountProfileRepository profileRepository;
    private final CrewMembershipRepository membershipRepository;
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
        Map<Long, List<CrewMembership>> memberships = membershipsByAccount(accounts);

        return accounts.stream()
                .map(account -> UserAdminSummary.from(
                        account,
                        profiles.get(account.getId()),
                        memberships.getOrDefault(account.getId(), List.of())
                ))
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
        return summary(target);
    }

    @Transactional
    public UserAdminSummary updateCrewRole(
            Long developerAccountId,
            Long targetAccountId,
            Long crewId,
            CrewRole role
    ) {
        requireDeveloper(developerAccountId);
        Account target = accountRepository.findById(targetAccountId)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
        CrewMembership membership = membershipRepository.findAllByAccount_IdAndStatus(
                        targetAccountId,
                        CrewMembershipStatus.ACTIVE
                ).stream()
                .filter(candidate -> candidate.getCrew().getId().equals(crewId))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Active crew membership not found"));

        if (membership.getRole() == CrewRole.CREW_CAPTAIN && role != CrewRole.CREW_CAPTAIN) {
            throw new IllegalStateException("Assign another crew captain to transfer the captain role");
        }

        if (role == CrewRole.CREW_CAPTAIN) {
            membershipRepository.findAllByCrewAndStatusAndRole(
                    membership.getCrew(),
                    CrewMembershipStatus.ACTIVE,
                    CrewRole.CREW_CAPTAIN
            ).stream()
                    .filter(currentCaptain -> !Objects.equals(currentCaptain.getId(), membership.getId()))
                    .forEach(currentCaptain -> currentCaptain.changeRole(CrewRole.CREW_MANAGER));
        }

        membership.changeRole(role);
        return summary(target);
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

    private UserAdminSummary summary(Account account) {
        AccountProfile profile = profileRepository.findByAccount(account).orElse(null);
        List<CrewMembership> memberships = membershipRepository.findAllByAccount_IdAndStatus(
                account.getId(),
                CrewMembershipStatus.ACTIVE
        );
        return UserAdminSummary.from(account, profile, memberships);
    }

    private Map<Long, List<CrewMembership>> membershipsByAccount(List<Account> accounts) {
        if (accounts.isEmpty()) {
            return Map.of();
        }
        return membershipRepository.findAllByAccount_IdInAndStatus(
                        accounts.stream().map(Account::getId).toList(),
                        CrewMembershipStatus.ACTIVE
                ).stream()
                .collect(Collectors.groupingBy(membership -> membership.getAccount().getId()));
    }

    public record UserAdminSummary(
            Long accountId,
            String userCode,
            String name,
            AccountStatus accountStatus,
            AccountType userType,
            UniversityVerificationStatus universityVerificationStatus,
            boolean platformAdmin,
            LocalDateTime createdAt,
            List<CrewMembershipSummary> crewMemberships
    ) {
        static UserAdminSummary from(
                Account account,
                AccountProfile profile,
                List<CrewMembership> memberships
        ) {
            return new UserAdminSummary(
                    account.getId(),
                    account.getPublicCode(),
                    profile == null ? "" : profile.getDisplayName(),
                    account.getStatus(),
                    account.getUserType(),
                    account.getUniversityVerificationStatus(),
                    account.isPlatformAdmin(),
                    account.getCreatedAt(),
                    memberships.stream().map(CrewMembershipSummary::from).toList()
            );
        }
    }

    public record CrewMembershipSummary(
            Long crewId,
            String crewCode,
            String crewName,
            CrewRole role
    ) {
        static CrewMembershipSummary from(CrewMembership membership) {
            return new CrewMembershipSummary(
                    membership.getCrew().getId(),
                    membership.getCrew().getPublicCode(),
                    membership.getCrew().getName(),
                    membership.getRole()
            );
        }
    }
}
