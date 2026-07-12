package com.boardbuddy.boardbuddyserver.party.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewPartyManagerAssignment;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewPartyManagerAssignmentRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.party.domain.OrganizerGroupInvitationStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroup;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupCrew;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupInvitation;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupRole;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyOrganizerGroupCrewRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyOrganizerGroupInvitationRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyOrganizerGroupMembershipRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyOrganizerGroupRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

@Service
@RequiredArgsConstructor
public class OrganizerGroupService {

    private static final List<PartyOrganizerGroupRole> PARTY_MANAGER_ROLES = List.of(
            PartyOrganizerGroupRole.PARTY_GROUP_OWNER,
            PartyOrganizerGroupRole.PARTY_GROUP_MANAGER
    );

    private final AccountRepository accountRepository;
    private final CrewMembershipRepository crewMembershipRepository;
    private final CrewPartyManagerAssignmentRepository partyManagerAssignmentRepository;
    private final PartyOrganizerGroupRepository groupRepository;
    private final PartyOrganizerGroupMembershipRepository membershipRepository;
    private final PartyOrganizerGroupCrewRepository groupCrewRepository;
    private final PartyOrganizerGroupInvitationRepository invitationRepository;

    @Transactional
    public PartyOrganizerGroup create(Long accountId, String name) {
        Account creator = requireAccount(accountId);
        CrewMembership crewMembership = requireActivePartyManagerCrew(creator);
        PartyOrganizerGroup group = groupRepository.save(PartyOrganizerGroup.builder()
                .name(name.trim())
                .build());
        membershipRepository.save(PartyOrganizerGroupMembership.builder()
                .partyOrganizerGroup(group)
                .account(creator)
                .crew(crewMembership.getCrew())
                .role(PartyOrganizerGroupRole.PARTY_GROUP_OWNER)
                .build());
        groupCrewRepository.save(PartyOrganizerGroupCrew.builder()
                .partyOrganizerGroup(group)
                .crew(crewMembership.getCrew())
                .build());
        return group;
    }

    @Transactional(readOnly = true)
    public List<PartyOrganizerGroup> listForAccount(Long accountId) {
        Account account = requireAccount(accountId);
        if (account.isPlatformAdmin()) {
            return groupRepository.findAll();
        }
        return membershipRepository.findByAccountId(accountId).stream()
                .map(PartyOrganizerGroupMembership::getPartyOrganizerGroup)
                .toList();
    }

    @Transactional(readOnly = true)
    public PartyOrganizerGroup getVisibleGroup(Long accountId, Long groupId) {
        Account account = requireAccount(accountId);
        PartyOrganizerGroup group = requireGroup(groupId);
        if (!account.isPlatformAdmin() && !isMember(account, groupId)) {
            throw new ForbiddenException("You do not belong to this organizer group");
        }
        return group;
    }

    @Transactional(readOnly = true)
    public List<PartyOrganizerGroupMembership> listMembers(Long accountId, Long groupId) {
        getVisibleGroup(accountId, groupId);
        return membershipRepository.findByPartyOrganizerGroupId(groupId);
    }

    @Transactional(readOnly = true)
    public List<PartyOrganizerGroupCrew> listCrews(Long accountId, Long groupId) {
        getVisibleGroup(accountId, groupId);
        return groupCrewRepository.findByPartyOrganizerGroupId(groupId);
    }

    @Transactional(readOnly = true)
    public List<PartyOrganizerGroupCrew> getCrewSnapshot(Long groupId) {
        return groupCrewRepository.findByPartyOrganizerGroupId(groupId);
    }

    @Transactional
    public PartyOrganizerGroupInvitation invite(
            Long accountId,
            Long groupId,
            Long targetAccountId,
            PartyOrganizerGroupRole proposedRole
    ) {
        Account inviter = requireAccount(accountId);
        requireCertifiedRole(inviter, groupId, List.of(PartyOrganizerGroupRole.PARTY_GROUP_OWNER),
                "Only a certified party group owner can invite managers");
        if (proposedRole == PartyOrganizerGroupRole.PARTY_GROUP_OWNER) {
            throw new IllegalArgumentException("Invitations may grant PARTY_GROUP_MANAGER or PARTY_GROUP_VIEWER only");
        }

        PartyOrganizerGroup group = requireGroup(groupId);
        Account target = requireAccount(targetAccountId);
        CrewMembership targetCrewMembership = requireActivePartyManagerCrew(target);
        if (membershipRepository.existsByPartyOrganizerGroupIdAndAccountId(groupId, targetAccountId)) {
            throw new IllegalStateException("Manager already belongs to this organizer group");
        }
        if (invitationRepository.existsByPartyOrganizerGroupIdAndInvitedAccountIdAndStatus(
                groupId, targetAccountId, OrganizerGroupInvitationStatus.PENDING
        )) {
            throw new IllegalStateException("A pending invitation already exists for this manager");
        }

        return invitationRepository.save(PartyOrganizerGroupInvitation.builder()
                .partyOrganizerGroup(group)
                .invitedAccount(target)
                .invitedCrew(targetCrewMembership.getCrew())
                .invitedByAccount(inviter)
                .proposedRole(proposedRole)
                .status(OrganizerGroupInvitationStatus.PENDING)
                .build());
    }

    @Transactional(readOnly = true)
    public List<PartyOrganizerGroupInvitation> listPendingForAccount(Long accountId) {
        requireAccount(accountId);
        return invitationRepository.findByInvitedAccountIdAndStatusOrderByCreatedAtDesc(
                accountId, OrganizerGroupInvitationStatus.PENDING
        );
    }

    @Transactional(readOnly = true)
    public List<PartyOrganizerGroupInvitation> listInvitations(Long accountId, Long groupId) {
        getVisibleGroup(accountId, groupId);
        return invitationRepository.findByPartyOrganizerGroupIdOrderByCreatedAtDesc(groupId);
    }

    @Transactional
    public PartyOrganizerGroupMembership acceptInvitation(Long accountId, Long invitationId) {
        Account account = requireAccount(accountId);
        PartyOrganizerGroupInvitation invitation = invitationRepository.findByIdAndInvitedAccountId(invitationId, accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Invitation not found"));
        CrewMembership currentCrewMembership = requireActivePartyManagerCrew(account);
        if (!currentCrewMembership.getCrew().getId().equals(invitation.getInvitedCrew().getId())) {
            throw new IllegalStateException("Invitation crew no longer matches the manager's active crew");
        }

        invitation.accept(LocalDateTime.now());
        PartyOrganizerGroupMembership membership = membershipRepository
                .findByPartyOrganizerGroupIdAndAccountId(invitation.getPartyOrganizerGroup().getId(), accountId)
                .orElseGet(() -> membershipRepository.save(PartyOrganizerGroupMembership.builder()
                        .partyOrganizerGroup(invitation.getPartyOrganizerGroup())
                        .account(account)
                        .crew(currentCrewMembership.getCrew())
                        .role(invitation.getProposedRole())
                        .build()));
        ensureGroupCrew(invitation.getPartyOrganizerGroup(), currentCrewMembership);
        invitationRepository.save(invitation);
        return membership;
    }

    @Transactional
    public void declineInvitation(Long accountId, Long invitationId) {
        requireAccount(accountId);
        PartyOrganizerGroupInvitation invitation = invitationRepository.findByIdAndInvitedAccountId(invitationId, accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Invitation not found"));
        invitation.decline(LocalDateTime.now());
        invitationRepository.save(invitation);
    }

    @Transactional
    public void revokeInvitation(Long accountId, Long groupId, Long invitationId) {
        Account account = requireAccount(accountId);
        requireCertifiedRole(account, groupId, List.of(PartyOrganizerGroupRole.PARTY_GROUP_OWNER),
                "Only a certified party group owner can revoke invitations");
        PartyOrganizerGroupInvitation invitation = invitationRepository.findById(invitationId)
                .filter(item -> item.getPartyOrganizerGroup().getId().equals(groupId))
                .orElseThrow(() -> new ResourceNotFoundException("Invitation not found"));
        invitation.revoke(LocalDateTime.now());
        invitationRepository.save(invitation);
    }

    @Transactional
    public void removeMember(Long accountId, Long groupId, Long targetAccountId) {
        Account actor = requireAccount(accountId);
        if (!actor.isPlatformAdmin()) {
            requireCertifiedRole(actor, groupId, List.of(PartyOrganizerGroupRole.PARTY_GROUP_OWNER),
                    "Only a certified party group owner or platform admin can remove members");
        }
        PartyOrganizerGroupMembership membership = membershipRepository
                .findByPartyOrganizerGroupIdAndAccountId(groupId, targetAccountId)
                .orElseThrow(() -> new ResourceNotFoundException("Membership not found"));
        if (membership.getRole() == PartyOrganizerGroupRole.PARTY_GROUP_OWNER && !actor.isPlatformAdmin()) {
            long ownerCount = membershipRepository.findByPartyOrganizerGroupId(groupId).stream()
                    .filter(item -> item.getRole() == PartyOrganizerGroupRole.PARTY_GROUP_OWNER)
                    .count();
            if (ownerCount <= 1) {
                throw new IllegalStateException("Cannot remove the last party group owner");
            }
        }

        Long crewId = membership.getCrew() == null ? null : membership.getCrew().getId();
        membershipRepository.delete(membership);
        membershipRepository.flush();
        if (crewId != null && !membershipRepository.existsByPartyOrganizerGroupIdAndCrewId(groupId, crewId)) {
            groupCrewRepository.deleteByPartyOrganizerGroupIdAndCrewId(groupId, crewId);
        }
    }

    @Transactional(readOnly = true)
    public PartyOrganizerGroup requireGroup(Long groupId) {
        return groupRepository.findById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Organizer group not found"));
    }

    @Transactional(readOnly = true)
    public boolean canManageParties(Account account, Long groupId) {
        return hasCertifiedRole(account, groupId, PARTY_MANAGER_ROLES);
    }

    @Transactional(readOnly = true)
    public boolean isMember(Account account, Long groupId) {
        return membershipRepository.existsByPartyOrganizerGroupIdAndAccountId(groupId, account.getId());
    }

    @Transactional(readOnly = true)
    public List<PartyOrganizerGroupMembership> membershipsFor(Account account) {
        return membershipRepository.findByAccountId(account.getId());
    }

    private void ensureGroupCrew(PartyOrganizerGroup group, CrewMembership crewMembership) {
        if (!groupCrewRepository.existsByPartyOrganizerGroupIdAndCrewId(group.getId(), crewMembership.getCrew().getId())) {
            groupCrewRepository.save(PartyOrganizerGroupCrew.builder()
                    .partyOrganizerGroup(group)
                    .crew(crewMembership.getCrew())
                    .build());
        }
    }

    private void requireCertifiedRole(Account account, Long groupId, Collection<PartyOrganizerGroupRole> roles, String message) {
        if (!hasCertifiedRole(account, groupId, roles)) {
            throw new ForbiddenException(message);
        }
    }

    private boolean hasCertifiedRole(Account account, Long groupId, Collection<PartyOrganizerGroupRole> roles) {
        PartyOrganizerGroupMembership organizerMembership = membershipRepository
                .findByPartyOrganizerGroupIdAndAccountId(groupId, account.getId())
                .orElse(null);
        if (organizerMembership == null || !roles.contains(organizerMembership.getRole()) || organizerMembership.getCrew() == null) {
            return false;
        }
        CrewMembership activeCrewMembership = crewMembershipRepository
                .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
                .orElse(null);
        return activeCrewMembership != null
                && activeCrewMembership.getCrew().getId().equals(organizerMembership.getCrew().getId())
                && partyManagerAssignmentRepository.existsByCrewAndAccount(activeCrewMembership.getCrew(), account)
                && activeCrewMembership.getCrew().isActive();
    }

    private CrewMembership requireActivePartyManagerCrew(Account account) {
        CrewMembership membership = crewMembershipRepository
                .findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)
                .orElseThrow(() -> new ForbiddenException("An active party manager crew membership is required"));
        if (!membership.getCrew().isActive()
                || !partyManagerAssignmentRepository.existsByCrewAndAccount(membership.getCrew(), account)) {
            throw new ForbiddenException("An active PARTY_MANAGER assignment is required");
        }
        return membership;
    }

    private Account requireAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
    }
}
