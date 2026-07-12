package com.boardbuddy.boardbuddyserver.crew.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewPartyManagerAssignment;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.OperationPermission;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewPartyManagerAssignmentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class CrewPermissionService {

    private final AccountRepository accountRepository;
    private final AccountProfileRepository accountProfileRepository;
    private final CoreCrewRepository crewRepository;
    private final CrewMembershipRepository membershipRepository;
    private final CrewPartyManagerAssignmentRepository partyManagerAssignmentRepository;

    @Transactional(readOnly = true)
    public boolean canManageReservations(Account account, CoreCrew crew) {
        return account.isPlatformAdmin() || activeMembership(account, crew)
                .map(membership -> membership.getRole() == CrewRole.CREW_MANAGER || membership.getRole() == CrewRole.CREW_CAPTAIN)
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean isPartyManager(Account account, CoreCrew crew) {
        return account.isPlatformAdmin()
                || (crew.isActive()
                && activeMembership(account, crew).isPresent()
                && partyManagerAssignmentRepository.existsByCrewAndAccount(crew, account));
    }

    @Transactional(readOnly = true)
    public boolean canAssignPartyManagers(Account account, CoreCrew crew) {
        return account.isPlatformAdmin() || activeMembership(account, crew)
                .map(membership -> membership.getRole() == CrewRole.CREW_CAPTAIN)
                .orElse(false);
    }

    @Transactional
    public CrewPartyManagerAssignment grantPartyManager(Long actorId, Long crewId, Long targetAccountId) {
        Account actor = requireAccount(actorId);
        CoreCrew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new ResourceNotFoundException("Crew not found"));
        if (!canAssignPartyManagers(actor, crew)) {
            throw new ForbiddenException("Only the crew captain can assign party managers");
        }
        Account target = requireAccount(targetAccountId);
        if (activeMembership(target, crew).isEmpty()) {
            throw new IllegalArgumentException("Party manager must be an active crew member");
        }
        return partyManagerAssignmentRepository.findByCrewAndAccount(crew, target)
                .orElseGet(() -> partyManagerAssignmentRepository.save(CrewPartyManagerAssignment.builder()
                        .crew(crew)
                        .account(target)
                        .grantedByAccount(actor)
                        .build()));
    }

    @Transactional
    public void revokePartyManager(Long actorId, Long crewId, Long targetAccountId) {
        Account actor = requireAccount(actorId);
        CoreCrew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new ResourceNotFoundException("Crew not found"));
        if (!canAssignPartyManagers(actor, crew)) {
            throw new ForbiddenException("Only the crew captain can remove party managers");
        }
        partyManagerAssignmentRepository.findByCrewAndAccount(crew, requireAccount(targetAccountId))
                .ifPresent(partyManagerAssignmentRepository::delete);
    }

    @Transactional(readOnly = true)
    public List<CrewMemberAccess> listCrewMemberAccess(Long accountId, Long crewId) {
        Account requester = requireAccount(accountId);
        CoreCrew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new ResourceNotFoundException("Crew not found"));
        if (!requester.isPlatformAdmin() && activeMembership(requester, crew).isEmpty()) {
            throw new ForbiddenException("An active crew membership is required");
        }
        return membershipRepository.findAllByCrewAndStatus(crew, CrewMembershipStatus.ACTIVE).stream()
                .map(membership -> new CrewMemberAccess(
                        membership.getAccount().getId(),
                        accountProfileRepository.findByAccount(membership.getAccount())
                                .map(profile -> profile.getDisplayName())
                                .orElse(null),
                        membership.getRole(),
                        partyManagerAssignmentRepository.existsByCrewAndAccount(crew, membership.getAccount())
                ))
                .toList();
    }

    @Transactional(readOnly = true)
    public Set<OperationPermission> permissionsFor(Account account) {
        if (account.isPlatformAdmin()) {
            return EnumSet.allOf(OperationPermission.class);
        }
        EnumSet<OperationPermission> permissions = EnumSet.noneOf(OperationPermission.class);
        List<CrewMembership> memberships = membershipRepository.findAllByAccount_IdAndStatus(account.getId(), CrewMembershipStatus.ACTIVE);
        for (CrewMembership membership : memberships) {
            if (!membership.getCrew().isActive()) continue;
            if (membership.getRole() == CrewRole.CREW_MANAGER || membership.getRole() == CrewRole.CREW_CAPTAIN) {
                permissions.add(OperationPermission.RESERVATIONS_MANAGE);
            }
            if (membership.getRole() == CrewRole.CREW_CAPTAIN) {
                permissions.add(OperationPermission.CREW_MEMBERS_MANAGE);
                permissions.add(OperationPermission.CREW_PARTY_MANAGERS_ASSIGN);
            }
        }
        for (CrewPartyManagerAssignment assignment : partyManagerAssignmentRepository.findByAccountId(account.getId())) {
            if (assignment.getCrew().isActive() && activeMembership(account, assignment.getCrew()).isPresent()) {
                permissions.add(OperationPermission.PARTIES_CREATE);
                permissions.add(OperationPermission.PARTY_GROUPS_CREATE);
            }
        }
        return permissions;
    }

    private java.util.Optional<CrewMembership> activeMembership(Account account, CoreCrew crew) {
        return membershipRepository.findByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE);
    }

    private Account requireAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
    }

    public record CrewMemberAccess(Long accountId, String displayName, CrewRole crewRole, boolean partyManager) { }
}
