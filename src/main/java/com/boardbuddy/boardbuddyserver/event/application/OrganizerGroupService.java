package com.boardbuddy.boardbuddyserver.event.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess;
import com.boardbuddy.boardbuddyserver.event.domain.OrganizerGroupInvitationStatus;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupCrew;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInvitation;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupCrewRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupInvitationRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OrganizerGroupService {

    private static final List<EventOrganizerGroupRole> EVENT_MANAGER_ROLES = List.of(
            EventOrganizerGroupRole.EVENT_GROUP_OWNER,
            EventOrganizerGroupRole.EVENT_GROUP_MANAGER
    );

    private final AccountRepository accountRepository;
    private final AccountProfileRepository accountProfileRepository;
    private final CrewMembershipRepository crewMembershipRepository;
    private final CrewEventManagerAssignmentRepository eventManagerAssignmentRepository;
    private final EventOrganizerGroupRepository groupRepository;
    private final EventOrganizerGroupMembershipRepository membershipRepository;
    private final EventOrganizerGroupCrewRepository groupCrewRepository;
    private final EventOrganizerGroupInvitationRepository invitationRepository;
    private final SchoolManagementDeveloperAccess developerAccess;

    @Transactional
    public EventOrganizerGroup create(Long accountId, String name) {
        Account creator = requireAccount(accountId);
        CrewMembership crewMembership = requireActiveEventManagerCrew(creator);
        EventOrganizerGroup group = groupRepository.save(EventOrganizerGroup.builder()
                .name(name.trim())
                .build());
        membershipRepository.save(EventOrganizerGroupMembership.builder()
                .eventOrganizerGroup(group)
                .account(creator)
                .crew(crewMembership.getCrew())
                .role(EventOrganizerGroupRole.EVENT_GROUP_OWNER)
                .build());
        groupCrewRepository.save(EventOrganizerGroupCrew.builder()
                .eventOrganizerGroup(group)
                .crew(crewMembership.getCrew())
                .build());
        return group;
    }

    @Transactional(readOnly = true)
    public List<EventOrganizerGroup> listForAccount(Long accountId) {
        Account account = requireAccount(accountId);
        if (account.isPlatformAdmin()) {
            return groupRepository.findAll();
        }
        return membershipRepository.findByAccountId(accountId).stream()
                .map(EventOrganizerGroupMembership::getEventOrganizerGroup)
                .toList();
    }

    @Transactional(readOnly = true)
    public EventOrganizerGroup getVisibleGroup(Long accountId, Long groupId) {
        Account account = requireAccount(accountId);
        EventOrganizerGroup group = requireGroup(groupId);
        if (!account.isPlatformAdmin() && !isMember(account, groupId)) {
            throw new ForbiddenException("You do not belong to this organizer group");
        }
        return group;
    }

    @Transactional(readOnly = true)
    public EventOrganizerGroup requireInviteLinkManagement(Long accountId, Long groupId) {
        Account account = requireAccount(accountId);
        requireCertifiedRole(
                account,
                groupId,
                List.of(EventOrganizerGroupRole.EVENT_GROUP_OWNER),
                "Only a certified event group owner can manage invitation links"
        );
        return requireGroup(groupId);
    }

    @Transactional(readOnly = true)
    public List<EventOrganizerGroupMembership> listMembers(Long accountId, Long groupId) {
        getVisibleGroup(accountId, groupId);
        return membershipRepository.findByEventOrganizerGroupId(groupId);
    }

    @Transactional(readOnly = true)
    public String getMemberDisplayName(EventOrganizerGroupMembership membership) {
        return accountProfileRepository.findByAccount(membership.getAccount())
                .map(profile -> profile.getDisplayName())
                .orElse("Name unavailable");
    }

    @Transactional(readOnly = true)
    public List<DirectAddCandidate> searchDirectAddCandidates(Long accountId, Long groupId, String query) {
        requireDeveloperAccess(accountId);
        requireGroup(groupId);
        String normalizedQuery = query == null ? "" : query.trim();
        if (normalizedQuery.length() < 2) {
            return List.of();
        }
        return crewMembershipRepository.searchEligibleOrganizerCandidates(
                        groupId,
                        normalizedQuery,
                        CrewMembershipStatus.ACTIVE,
                        CrewStatus.ACTIVE,
                        CrewRole.CREW_CAPTAIN,
                        PageRequest.of(0, 20)
                ).stream()
                .map(membership -> new DirectAddCandidate(
                        membership.getAccount().getId(),
                        accountProfileRepository.findByAccount(membership.getAccount())
                                .map(profile -> profile.getDisplayName())
                                .orElse("User " + membership.getAccount().getId()),
                        membership.getCrew().getId(),
                        membership.getCrew().getName(),
                        membership.getRole()
                ))
                .toList();
    }

    @Transactional
    public EventOrganizerGroupMembership addMemberDirectly(
            Long accountId,
            Long groupId,
            Long targetAccountId,
            EventOrganizerGroupRole role
    ) {
        requireDeveloperAccess(accountId);
        if (role == null || role == EventOrganizerGroupRole.EVENT_GROUP_OWNER) {
            throw new IllegalArgumentException("Direct add may grant EVENT_GROUP_MANAGER or EVENT_GROUP_VIEWER only");
        }
        if (membershipRepository.existsByEventOrganizerGroupIdAndAccountId(groupId, targetAccountId)) {
            throw new IllegalStateException("Manager already belongs to this organizer group");
        }

        Account target = requireAccount(targetAccountId);
        CrewMembership targetCrewMembership = requireActiveEventManagerCrew(target);
        EventOrganizerGroupMembership membership = membershipRepository.save(
                EventOrganizerGroupMembership.builder()
                        .eventOrganizerGroup(requireGroup(groupId))
                        .account(target)
                        .crew(targetCrewMembership.getCrew())
                        .role(role)
                        .build()
        );
        ensureGroupCrew(membership.getEventOrganizerGroup(), targetCrewMembership);
        return membership;
    }

    @Transactional(readOnly = true)
    public List<EventOrganizerGroupCrew> listCrews(Long accountId, Long groupId) {
        getVisibleGroup(accountId, groupId);
        return groupCrewRepository.findByEventOrganizerGroupId(groupId);
    }

    @Transactional(readOnly = true)
    public List<EventOrganizerGroupCrew> getCrewSnapshot(Long groupId) {
        return groupCrewRepository.findByEventOrganizerGroupId(groupId);
    }

    @Transactional
    public EventOrganizerGroupInvitation invite(
            Long accountId,
            Long groupId,
            String targetAccountCode,
            EventOrganizerGroupRole proposedRole
    ) {
        Account inviter = requireAccount(accountId);
        requireCertifiedRole(inviter, groupId, List.of(EventOrganizerGroupRole.EVENT_GROUP_OWNER),
                "Only a certified event group owner can invite managers");
        if (proposedRole == EventOrganizerGroupRole.EVENT_GROUP_OWNER) {
            throw new IllegalArgumentException("Invitations may grant EVENT_GROUP_MANAGER or EVENT_GROUP_VIEWER only");
        }

        EventOrganizerGroup group = requireGroup(groupId);
        Account target = accountRepository.findByPublicCode(targetAccountCode.trim().toUpperCase())
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
        Long targetAccountId = target.getId();
        CrewMembership targetCrewMembership = requireActiveEventManagerCrew(target);
        if (membershipRepository.existsByEventOrganizerGroupIdAndAccountId(groupId, targetAccountId)) {
            throw new IllegalStateException("Manager already belongs to this organizer group");
        }
        if (invitationRepository.existsByEventOrganizerGroupIdAndInvitedAccountIdAndStatus(
                groupId, targetAccountId, OrganizerGroupInvitationStatus.PENDING
        )) {
            throw new IllegalStateException("A pending invitation already exists for this manager");
        }

        return invitationRepository.save(EventOrganizerGroupInvitation.builder()
                .eventOrganizerGroup(group)
                .invitedAccount(target)
                .invitedCrew(targetCrewMembership.getCrew())
                .invitedByAccount(inviter)
                .proposedRole(proposedRole)
                .status(OrganizerGroupInvitationStatus.PENDING)
                .build());
    }

    @Transactional(readOnly = true)
    public List<EventOrganizerGroupInvitation> listPendingForAccount(Long accountId) {
        requireAccount(accountId);
        return invitationRepository.findByInvitedAccountIdAndStatusOrderByCreatedAtDesc(
                accountId, OrganizerGroupInvitationStatus.PENDING
        );
    }

    @Transactional(readOnly = true)
    public List<EventOrganizerGroupInvitation> listInvitations(Long accountId, Long groupId) {
        getVisibleGroup(accountId, groupId);
        return invitationRepository.findByEventOrganizerGroupIdOrderByCreatedAtDesc(groupId);
    }

    @Transactional
    public EventOrganizerGroupMembership acceptInvitation(Long accountId, Long invitationId) {
        Account account = requireAccount(accountId);
        EventOrganizerGroupInvitation invitation = invitationRepository.findByIdAndInvitedAccountId(invitationId, accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Invitation not found"));
        CrewMembership currentCrewMembership = requireActiveEventManagerCrew(account);
        if (!currentCrewMembership.getCrew().getId().equals(invitation.getInvitedCrew().getId())) {
            throw new IllegalStateException("Invitation crew no longer matches the manager's active crew");
        }

        invitation.accept(LocalDateTime.now());
        EventOrganizerGroupMembership membership = membershipRepository
                .findByEventOrganizerGroupIdAndAccountId(invitation.getEventOrganizerGroup().getId(), accountId)
                .orElseGet(() -> membershipRepository.save(EventOrganizerGroupMembership.builder()
                        .eventOrganizerGroup(invitation.getEventOrganizerGroup())
                        .account(account)
                        .crew(currentCrewMembership.getCrew())
                        .role(invitation.getProposedRole())
                        .build()));
        ensureGroupCrew(invitation.getEventOrganizerGroup(), currentCrewMembership);
        invitationRepository.save(invitation);
        return membership;
    }

    @Transactional
    public void declineInvitation(Long accountId, Long invitationId) {
        requireAccount(accountId);
        EventOrganizerGroupInvitation invitation = invitationRepository.findByIdAndInvitedAccountId(invitationId, accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Invitation not found"));
        invitation.decline(LocalDateTime.now());
        invitationRepository.save(invitation);
    }

    @Transactional
    public void revokeInvitation(Long accountId, Long groupId, Long invitationId) {
        Account account = requireAccount(accountId);
        requireCertifiedRole(account, groupId, List.of(EventOrganizerGroupRole.EVENT_GROUP_OWNER),
                "Only a certified event group owner can revoke invitations");
        EventOrganizerGroupInvitation invitation = invitationRepository.findById(invitationId)
                .filter(item -> item.getEventOrganizerGroup().getId().equals(groupId))
                .orElseThrow(() -> new ResourceNotFoundException("Invitation not found"));
        invitation.revoke(LocalDateTime.now());
        invitationRepository.save(invitation);
    }

    @Transactional
    public void removeMember(Long accountId, Long groupId, Long targetAccountId) {
        Account actor = requireAccount(accountId);
        if (!actor.isPlatformAdmin()) {
            requireCertifiedRole(actor, groupId, List.of(EventOrganizerGroupRole.EVENT_GROUP_OWNER),
                    "Only a certified event group owner or platform admin can remove members");
        }
        EventOrganizerGroupMembership membership = membershipRepository
                .findByEventOrganizerGroupIdAndAccountId(groupId, targetAccountId)
                .orElseThrow(() -> new ResourceNotFoundException("Membership not found"));
        if (membership.getRole() == EventOrganizerGroupRole.EVENT_GROUP_OWNER && !actor.isPlatformAdmin()) {
            long ownerCount = membershipRepository.findByEventOrganizerGroupId(groupId).stream()
                    .filter(item -> item.getRole() == EventOrganizerGroupRole.EVENT_GROUP_OWNER)
                    .count();
            if (ownerCount <= 1) {
                throw new IllegalStateException("Cannot remove the last event group owner");
            }
        }

        Long crewId = membership.getCrew() == null ? null : membership.getCrew().getId();
        membershipRepository.delete(membership);
        membershipRepository.flush();
        if (crewId != null && !membershipRepository.existsByEventOrganizerGroupIdAndCrewId(groupId, crewId)) {
            groupCrewRepository.deleteByEventOrganizerGroupIdAndCrewId(groupId, crewId);
        }
    }

    @Transactional
    public EventOrganizerGroupMembership transferOwnership(
            Long accountId,
            Long groupId,
            Long targetAccountId
    ) {
        Account currentOwner = requireAccount(accountId);
        requireCertifiedRole(
                currentOwner,
                groupId,
                List.of(EventOrganizerGroupRole.EVENT_GROUP_OWNER),
                "Only a certified event group owner can transfer ownership"
        );
        if (accountId.equals(targetAccountId)) {
            throw new IllegalArgumentException("Ownership must be transferred to another manager");
        }

        EventOrganizerGroupMembership ownerMembership = membershipRepository
                .findByEventOrganizerGroupIdAndAccountId(groupId, accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Owner membership not found"));
        EventOrganizerGroupMembership targetMembership = membershipRepository
                .findByEventOrganizerGroupIdAndAccountId(groupId, targetAccountId)
                .orElseThrow(() -> new ResourceNotFoundException("Target manager membership not found"));
        if (targetMembership.getRole() != EventOrganizerGroupRole.EVENT_GROUP_MANAGER) {
            throw new IllegalArgumentException("Ownership can only be transferred to an event group manager");
        }

        Account targetManager = targetMembership.getAccount();
        requireCertifiedRole(
                targetManager,
                groupId,
                List.of(EventOrganizerGroupRole.EVENT_GROUP_MANAGER),
                "Ownership can only be transferred to an active certified event group manager"
        );

        targetMembership.setRole(EventOrganizerGroupRole.EVENT_GROUP_OWNER);
        ownerMembership.setRole(EventOrganizerGroupRole.EVENT_GROUP_MANAGER);
        membershipRepository.saveAll(List.of(targetMembership, ownerMembership));
        return targetMembership;
    }

    @Transactional(readOnly = true)
    public EventOrganizerGroup requireGroup(Long groupId) {
        return groupRepository.findById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Organizer group not found"));
    }

    @Transactional(readOnly = true)
    public boolean canManageParties(Account account, Long groupId) {
        return hasCertifiedRole(account, groupId, EVENT_MANAGER_ROLES);
    }

    @Transactional(readOnly = true)
    public boolean canManageSensitiveResponses(Account account, Long groupId) {
        return account.isPlatformAdmin() || hasCertifiedRole(
                account,
                groupId,
                List.of(EventOrganizerGroupRole.EVENT_GROUP_OWNER)
        );
    }

    @Transactional(readOnly = true)
    public boolean isMember(Account account, Long groupId) {
        return membershipRepository.existsByEventOrganizerGroupIdAndAccountId(groupId, account.getId());
    }

    @Transactional(readOnly = true)
    public List<EventOrganizerGroupMembership> membershipsFor(Account account) {
        return membershipRepository.findByAccountId(account.getId());
    }

    private void ensureGroupCrew(EventOrganizerGroup group, CrewMembership crewMembership) {
        if (!groupCrewRepository.existsByEventOrganizerGroupIdAndCrewId(group.getId(), crewMembership.getCrew().getId())) {
            groupCrewRepository.save(EventOrganizerGroupCrew.builder()
                    .eventOrganizerGroup(group)
                    .crew(crewMembership.getCrew())
                    .build());
        }
    }

    private void requireCertifiedRole(Account account, Long groupId, Collection<EventOrganizerGroupRole> roles, String message) {
        if (!hasCertifiedRole(account, groupId, roles)) {
            throw new ForbiddenException(message);
        }
    }

    private boolean hasCertifiedRole(Account account, Long groupId, Collection<EventOrganizerGroupRole> roles) {
        EventOrganizerGroupMembership organizerMembership = membershipRepository
                .findByEventOrganizerGroupIdAndAccountId(groupId, account.getId())
                .orElse(null);
        if (organizerMembership == null || organizerMembership.getCrew() == null) {
            return false;
        }
        CrewMembership activeCrewMembership = crewMembershipRepository
                .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
                .orElse(null);
        if (activeCrewMembership == null
                || !activeCrewMembership.getCrew().getId().equals(organizerMembership.getCrew().getId())
                || !activeCrewMembership.getCrew().isActive()
                || !isEligibleOrganizerRepresentative(activeCrewMembership, account)) {
            return false;
        }
        return roles.contains(organizerMembership.getRole())
                || (activeCrewMembership.getRole() == CrewRole.CREW_CAPTAIN
                && roles.contains(EventOrganizerGroupRole.EVENT_GROUP_MANAGER));
    }

    private CrewMembership requireActiveEventManagerCrew(Account account) {
        CrewMembership membership = crewMembershipRepository
                .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("An active event manager crew membership is required"));
        if (!membership.getCrew().isActive()
                || (membership.getRole() != CrewRole.CREW_CAPTAIN
                && !eventManagerAssignmentRepository.existsByCrewAndAccount(membership.getCrew(), account))) {
            throw new ForbiddenException("A crew captain role or active EVENT_MANAGER assignment is required");
        }
        return membership;
    }

    private boolean isEligibleOrganizerRepresentative(CrewMembership membership, Account account) {
        return membership.getRole() == CrewRole.CREW_MANAGER
                || membership.getRole() == CrewRole.CREW_CAPTAIN
                || eventManagerAssignmentRepository.existsByCrewAndAccount(membership.getCrew(), account);
    }

    private Account requireAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
    }

    private void requireDeveloperAccess(Long accountId) {
        requireAccount(accountId);
        if (!developerAccess.isDeveloper(accountId)) {
            throw new ForbiddenException("Developer access is required for direct organizer group additions");
        }
    }

    public record DirectAddCandidate(
            Long accountId,
            String displayName,
            Long crewId,
            String crewName,
            CrewRole crewRole
    ) {}
}
