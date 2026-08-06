package com.boardbuddy.boardbuddyserver.crew.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.OperationPermission;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository;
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
    private final CrewEventManagerAssignmentRepository eventManagerAssignmentRepository;
    private final EventOrganizerGroupMembershipRepository organizerGroupMembershipRepository;

    @Transactional(readOnly = true)
    public boolean canManageReservations(Account account, CoreCrew crew) {
        return account.isPlatformAdmin() || activeMembership(account, crew)
                .map(membership -> membership.getRole() == CrewRole.CREW_MANAGER || membership.getRole() == CrewRole.CREW_CAPTAIN)
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean isEventManager(Account account, CoreCrew crew) {
        if (account.isPlatformAdmin()) {
            return true;
        }
        return crew.isActive() && activeMembership(account, crew)
                .map(membership -> membership.getRole() == CrewRole.CREW_CAPTAIN
                        || eventManagerAssignmentRepository.existsByCrewAndAccount(crew, account))
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public boolean canAssignEventManagers(Account account, CoreCrew crew) {
        return account.isPlatformAdmin() || activeMembership(account, crew)
                .map(membership -> membership.getRole() == CrewRole.CREW_CAPTAIN)
                .orElse(false);
    }

    @Transactional
    public CrewEventManagerAssignment grantEventManager(Long actorId, Long crewId, Long targetAccountId) {
        Account actor = requireAccount(actorId);
        CoreCrew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new ResourceNotFoundException("Crew not found"));
        if (!canAssignEventManagers(actor, crew)) {
            throw new ForbiddenException("Only the crew captain can assign event managers");
        }
        Account target = requireAccount(targetAccountId);
        if (activeMembership(target, crew).isEmpty()) {
            throw new IllegalArgumentException("Event manager must be an active crew member");
        }
        return eventManagerAssignmentRepository.findByCrewAndAccount(crew, target)
                .orElseGet(() -> eventManagerAssignmentRepository.save(CrewEventManagerAssignment.builder()
                        .crew(crew)
                        .account(target)
                        .grantedByAccount(actor)
                        .build()));
    }

    @Transactional
    public void revokeEventManager(Long actorId, Long crewId, Long targetAccountId) {
        Account actor = requireAccount(actorId);
        CoreCrew crew = crewRepository.findById(crewId)
                .orElseThrow(() -> new ResourceNotFoundException("Crew not found"));
        if (!canAssignEventManagers(actor, crew)) {
            throw new ForbiddenException("Only the crew captain can remove event managers");
        }
        eventManagerAssignmentRepository.findByCrewAndAccount(crew, requireAccount(targetAccountId))
                .ifPresent(eventManagerAssignmentRepository::delete);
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
                        membership.getRole() == CrewRole.CREW_CAPTAIN
                                || eventManagerAssignmentRepository.existsByCrewAndAccount(
                                        crew, membership.getAccount()
                                )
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
                permissions.add(OperationPermission.CREW_EVENT_MANAGERS_ASSIGN);
                permissions.add(OperationPermission.PARTIES_CREATE);
                permissions.add(OperationPermission.PARTIES_MANAGE);
                permissions.add(OperationPermission.EVENT_GROUPS_CREATE);
                permissions.add(OperationPermission.EVENT_GROUPS_MANAGE);
            }
        }
        for (CrewEventManagerAssignment assignment : eventManagerAssignmentRepository.findByAccountId(account.getId())) {
            if (assignment.getCrew().isActive() && activeMembership(account, assignment.getCrew()).isPresent()) {
                permissions.add(OperationPermission.PARTIES_CREATE);
                permissions.add(OperationPermission.EVENT_GROUPS_CREATE);
            }
        }
        organizerGroupMembershipRepository.findByAccountId(account.getId()).forEach(membership -> {
            permissions.add(OperationPermission.EVENT_GROUPS_VIEW);
            if (membership.getRole() == EventOrganizerGroupRole.EVENT_GROUP_OWNER
                    || membership.getRole() == EventOrganizerGroupRole.EVENT_GROUP_MANAGER) {
                permissions.add(OperationPermission.EVENT_GROUPS_MANAGE);
                permissions.add(OperationPermission.PARTIES_CREATE);
                permissions.add(OperationPermission.PARTIES_MANAGE);
            }
        });
        return permissions;
    }

    private java.util.Optional<CrewMembership> activeMembership(Account account, CoreCrew crew) {
        return membershipRepository.findByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE);
    }

    private Account requireAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
    }

    public record CrewMemberAccess(Long accountId, String displayName, CrewRole crewRole, boolean eventManager) { }
}
