package com.boardbuddy.boardbuddyserver.crew.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class CrewAdminService {

    private static final BCryptPasswordEncoder PIN_ENCODER = new BCryptPasswordEncoder();

    private final AccountRepository accountRepository;
    private final AccountProfileRepository profileRepository;
    private final SchoolRepository schoolRepository;
    private final CoreCrewRepository crewRepository;
    private final CrewMembershipRepository membershipRepository;
    private final SchoolManagementDeveloperAccess schoolManagementDeveloperAccess;

    @Transactional(readOnly = true)
    public AdminCrewData getAdminData(Long accountId, boolean mineOnly) {
        Account account = requireAccount(accountId);
        boolean developerAccess = schoolManagementDeveloperAccess.isDeveloper(accountId);
        List<CoreCrew> visibleCrews = developerAccess && !mineOnly
                ? crewRepository.findAll()
                : crewRepository.findAllByRequestedBy(account);
        List<Long> requesterIds = visibleCrews.stream()
                .map(CoreCrew::getRequestedBy)
                .filter(java.util.Objects::nonNull)
                .map(Account::getId)
                .distinct()
                .toList();
        Map<Long, RequesterDetails> requesterDetails = profileRepository.findAllById(requesterIds).stream()
                .collect(Collectors.toMap(
                        AccountProfile::getAccountId,
                        CrewAdminService::toRequesterDetails
                ));
        return new AdminCrewData(
                visibleCrews.stream()
                        .sorted((left, right) -> left.getName().compareToIgnoreCase(right.getName()))
                        .toList(),
                (developerAccess ? schoolRepository.findAll() : List.<School>of()).stream()
                        .sorted((left, right) -> left.getName().compareToIgnoreCase(right.getName()))
                        .toList(),
                developerAccess,
                requesterDetails
        );
    }

    @Transactional(readOnly = true)
    public RequesterDetails requesterDetails(CoreCrew crew) {
        if (crew.getRequestedBy() == null) return null;
        return profileRepository.findById(crew.getRequestedBy().getId())
                .map(CrewAdminService::toRequesterDetails)
                .orElse(null);
    }

    private static RequesterDetails toRequesterDetails(AccountProfile profile) {
        School school = profile.getSchool();
        return new RequesterDetails(
                maskName(profile.getDisplayName()),
                school == null ? null : school.getId(),
                school == null ? null : school.getName()
        );
    }

    static String maskName(String name) {
        if (name == null || name.isBlank()) return null;
        int[] characters = name.trim().codePoints().toArray();
        if (characters.length == 1) return "*";
        String first = new String(characters, 0, 1);
        if (characters.length == 2) return first + "*";
        String last = new String(characters, characters.length - 1, 1);
        return first + "*".repeat(characters.length - 2) + last;
    }

    @Transactional
    public CoreCrew create(Long accountId, CreateCrewCommand command) {
        Account requester = requireAccount(accountId);
        if (!requester.isActive()) {
            throw new ForbiddenException("An active account is required to request crew creation");
        }
        if (membershipRepository.findByAccountAndStatus(requester, CrewMembershipStatus.ACTIVE).isPresent()) {
            throw new IllegalStateException("An account with an active crew cannot request another crew");
        }
        if (crewRepository.existsByRequestedByAndApprovalStatus(requester, CrewApprovalStatus.PENDING)) {
            throw new IllegalStateException("A pending crew creation request already exists");
        }

        String name = command.name().trim();
        if (crewRepository.existsByAffiliatedSchoolIsNullAndNameIgnoreCaseAndApprovalStatusNot(
                name,
                CrewApprovalStatus.REJECTED
        )) {
            throw new IllegalStateException("A crew with this name already exists");
        }

        String pin = CrewPinGenerator.generate();

        return crewRepository.save(CoreCrew.builder()
                .name(name)
                // The current frontend requests school affiliation separately after creation.
                .affiliatedSchool(null)
                .status(CrewStatus.INACTIVE)
                .approvalStatus(CrewApprovalStatus.PENDING)
                .requestedBy(requester)
                .seasonHouseActive(false)
                .reservationOpenDay(null)
                .reservationOpenTime(null)
                .reservationOpenOffsetDays(null)
                // Season-house policies are configured separately after crew creation.
                .dailyCapacity(1)
                .capacityLimited(false)
                .reservationPeriodLimitDays(0)
                .crewPin(pin)
                .crewPinHash(PIN_ENCODER.encode(pin))
                .profileImageUrl(blankToNull(command.profileImageUrl()))
                .build());
    }

    @Transactional
    public CoreCrew review(Long reviewerAccountId, Long crewId, ReviewCrewCommand command) {
        Account reviewer = requireDeveloper(reviewerAccountId);
        CoreCrew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new ResourceNotFoundException("Crew not found"));

        if (command.decision() == CrewApprovalDecision.APPROVE) {
            Account requester = crew.getRequestedBy();
            if (requester == null) {
                throw new IllegalStateException("Crew request has no requester");
            }
            if (!requester.isActive()) {
                throw new IllegalStateException("Crew requester account is not active");
            }
            if (membershipRepository.findByAccountAndStatus(requester, CrewMembershipStatus.ACTIVE).isPresent()) {
                throw new IllegalStateException("Crew requester already belongs to an active crew");
            }

            crew.approve(reviewer, LocalDateTime.now(), command.note());
            membershipRepository.save(CrewMembership.builder()
                    .account(requester)
                    .crew(crew)
                    .role(CrewRole.CREW_CAPTAIN)
                    .managerAccess(true)
                    .status(CrewMembershipStatus.ACTIVE)
                    .joinedAt(LocalDateTime.now())
                    .build());
        } else {
            crew.reject(reviewer, LocalDateTime.now(), command.note());
        }
        return crew;
    }

    @Transactional
    public CoreCrew affiliateSchool(Long developerAccountId, Long crewId, Long schoolId) {
        requireDeveloper(developerAccountId);
        CoreCrew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new ResourceNotFoundException("Crew not found"));
        School school = schoolRepository.findByIdAndActiveTrue(schoolId)
                .orElseThrow(() -> new ResourceNotFoundException("Active school not found"));

        if (crew.getAffiliatedSchool() != null && crew.getAffiliatedSchool().getId().equals(schoolId)) {
            return crew;
        }
        if (crewRepository.existsByAffiliatedSchoolAndNameIgnoreCase(school, crew.getName())) {
            throw new IllegalStateException("A crew with this name already exists at the selected school");
        }

        crew.affiliateWith(school);
        return crew;
    }

    private Account requireAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
    }

    private Account requireDeveloper(Long accountId) {
        Account account = requireAccount(accountId);
        if (!schoolManagementDeveloperAccess.isDeveloper(accountId)) {
            throw new ForbiddenException("Developer account access is required");
        }
        return account;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    public record AdminCrewData(
            List<CoreCrew> crews,
            List<School> schools,
            boolean developerAccess,
            Map<Long, RequesterDetails> requesterDetails
    ) { }

    public record RequesterDetails(String name, Long schoolId, String schoolName) { }

    public record CreateCrewCommand(
            String name,
            String profileImageUrl
    ) { }

    public record ReviewCrewCommand(CrewApprovalDecision decision, String note) { }

    public enum CrewApprovalDecision {
        APPROVE,
        REJECT
    }

}
