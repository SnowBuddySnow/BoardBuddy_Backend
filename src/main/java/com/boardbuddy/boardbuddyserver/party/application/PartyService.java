package com.boardbuddy.boardbuddyserver.party.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.party.domain.JoinPolicy;
import com.boardbuddy.boardbuddyserver.party.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEventAllowedCrew;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroup;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupRole;
import com.boardbuddy.boardbuddyserver.party.domain.PartyParticipant;
import com.boardbuddy.boardbuddyserver.party.domain.PartyStatus;
import com.boardbuddy.boardbuddyserver.party.domain.VisibilityType;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyEventAllowedCrewRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyEventRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyOrganizerGroupMembershipRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyOrganizerGroupRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyParticipantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class PartyService {

    private final AccountRepository accountRepository;
    private final CoreCrewRepository crewRepository;
    private final CrewMembershipRepository crewMembershipRepository;
    private final PartyOrganizerGroupRepository organizerGroupRepository;
    private final PartyOrganizerGroupMembershipRepository groupMembershipRepository;
    private final PartyEventRepository partyEventRepository;
    private final PartyParticipantRepository participantRepository;
    private final PartyEventAllowedCrewRepository allowedCrewRepository;

    // --- Permission Check Helpers ---

    public boolean canCreateParty(Account user, PartyOrganizerGroup group) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        return groupMembershipRepository.existsByPartyOrganizerGroupIdAndAccountIdAndRoleIn(
                group.getId(),
                user.getId(),
                List.of(PartyOrganizerGroupRole.OWNER, PartyOrganizerGroupRole.EDITOR)
        );
    }

    public boolean canEditParty(Account user, PartyEvent party) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        return groupMembershipRepository.existsByPartyOrganizerGroupIdAndAccountIdAndRoleIn(
                party.getOrganizerGroup().getId(),
                user.getId(),
                List.of(PartyOrganizerGroupRole.OWNER, PartyOrganizerGroupRole.EDITOR)
        );
    }

    public boolean canDeleteParty(Account user, PartyEvent party) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        return groupMembershipRepository.existsByPartyOrganizerGroupIdAndAccountIdAndRoleIn(
                party.getOrganizerGroup().getId(),
                user.getId(),
                List.of(PartyOrganizerGroupRole.OWNER, PartyOrganizerGroupRole.EDITOR)
        );
    }

    public boolean canViewPartyDashboard(Account user, PartyEvent party) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        return groupMembershipRepository.existsByPartyOrganizerGroupIdAndAccountId(
                party.getOrganizerGroup().getId(),
                user.getId()
        );
    }

    public boolean canViewParty(Account user, PartyEvent party) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        // Organizer group members can view the party
        if (groupMembershipRepository.existsByPartyOrganizerGroupIdAndAccountId(
                party.getOrganizerGroup().getId(),
                user.getId()
        )) {
            return true;
        }
        // Active participants can view
        if (participantRepository.existsByPartyEventIdAndAccountIdAndStatusIn(
                party.getId(),
                user.getId(),
                List.of(ParticipantStatus.JOINED, ParticipantStatus.PENDING, ParticipantStatus.CANCELLED)
        )) {
            return true;
        }
        if (party.getVisibilityType() == VisibilityType.PUBLIC) {
            return true;
        }
        if (party.getVisibilityType() == VisibilityType.LINK_ONLY) {
            return true;
        }
        if (party.getVisibilityType() == VisibilityType.CREW_LIMITED) {
            List<PartyEventAllowedCrew> allowedCrews = allowedCrewRepository.findByPartyEventId(party.getId());
            for (PartyEventAllowedCrew allowed : allowedCrews) {
                if (crewMembershipRepository.existsByAccountAndCrewAndStatus(
                        user,
                        allowed.getCrew(),
                        CrewMembershipStatus.ACTIVE
                )) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean canJoinParty(Account user, PartyEvent party) {
        if (party.getStatus() != PartyStatus.OPEN) {
            return false;
        }
        if (!meetsPartyUserTypeRequirements(user, party)) {
            return false;
        }
        if (!canViewParty(user, party)) {
            return false;
        }
        long joinedCount = participantRepository.countByPartyEventIdAndStatus(party.getId(), ParticipantStatus.JOINED);
        if (joinedCount >= party.getCapacity()) {
            return false;
        }
        if (participantRepository.existsByPartyEventIdAndAccountIdAndStatus(
                party.getId(),
                user.getId(),
                ParticipantStatus.REMOVED
        )) {
            return false;
        }
        if (party.getJoinPolicy() == JoinPolicy.INVITE_ONLY) {
            return participantRepository.existsByPartyEventIdAndAccountIdAndStatus(
                    party.getId(),
                    user.getId(),
                    ParticipantStatus.PENDING
            );
        }
        return true;
    }

    // --- User-Facing APIs ---

    @Transactional(readOnly = true)
    public List<PartyEvent> listViewableParties(Long accountId) {
        Account user = getAccount(accountId);
        return partyEventRepository.findAll().stream()
                .filter(party -> canViewParty(user, party))
                .toList();
    }

    @Transactional(readOnly = true)
    public PartyEvent getParty(Long accountId, Long partyId) {
        Account user = getAccount(accountId);
        PartyEvent party = partyEventRepository.findById(partyId)
                .orElseThrow(() -> new ResourceNotFoundException("Party not found"));
        if (!canViewParty(user, party)) {
            throw new ResourceNotFoundException("Party not found"); // Visibility-safe 404
        }
        return party;
    }

    @Transactional
    public PartyParticipant joinParty(Long accountId, Long partyId) {
        Account user = getAccount(accountId);
        PartyEvent party = partyEventRepository.findById(partyId)
                .orElseThrow(() -> new ResourceNotFoundException("Party not found"));

        if (!canViewParty(user, party)) {
            throw new ResourceNotFoundException("Party not found"); // Visibility-safe 404
        }

        if (!meetsPartyUserTypeRequirements(user, party)) {
            throw new ForbiddenException("KUSBF party requires a KUSBF account with an active KUSBF crew");
        }

        if (party.getStatus() != PartyStatus.OPEN) {
            throw new IllegalStateException("Closed party cannot be joined");
        }

        long joinedCount = participantRepository.countByPartyEventIdAndStatus(party.getId(), ParticipantStatus.JOINED);
        if (joinedCount >= party.getCapacity()) {
            throw new IllegalStateException("Party capacity exceeded");
        }

        if (participantRepository.existsByPartyEventIdAndAccountIdAndStatus(
                party.getId(),
                user.getId(),
                ParticipantStatus.REMOVED
        )) {
            throw new ForbiddenException("You have been removed from this party");
        }

        ParticipantStatus targetStatus = party.getJoinPolicy() == JoinPolicy.APPROVAL_REQUIRED
                ? ParticipantStatus.PENDING
                : ParticipantStatus.JOINED;

        if (party.getJoinPolicy() == JoinPolicy.INVITE_ONLY) {
            PartyParticipant invite = participantRepository.findByPartyEventIdAndAccountIdAndStatus(
                    party.getId(),
                    user.getId(),
                    ParticipantStatus.PENDING
            ).orElseThrow(() -> new ForbiddenException("Invite required to join this party"));
            invite.setStatus(ParticipantStatus.JOINED);
            return participantRepository.save(invite);
        }

        PartyParticipant existing = participantRepository.findByPartyEventIdAndAccountId(party.getId(), user.getId())
                .orElse(null);

        if (existing != null) {
            if (existing.getStatus() == ParticipantStatus.JOINED || existing.getStatus() == ParticipantStatus.PENDING) {
                return existing; // Already joined/pending
            }
            existing.setStatus(targetStatus);
            existing.setCancelledAt(null);
            return participantRepository.save(existing);
        }

        PartyParticipant participant = PartyParticipant.builder()
                .partyEvent(party)
                .account(user)
                .status(targetStatus)
                .joinedAt(LocalDateTime.now())
                .build();

        return participantRepository.save(participant);
    }

    @Transactional
    public PartyParticipant cancelParticipation(Long accountId, Long partyId) {
        Account user = getAccount(accountId);
        PartyEvent party = partyEventRepository.findById(partyId)
                .orElseThrow(() -> new ResourceNotFoundException("Party not found"));

        if (!canViewParty(user, party)) {
            throw new ResourceNotFoundException("Party not found");
        }

        PartyParticipant participant = participantRepository.findByPartyEventIdAndAccountId(party.getId(), user.getId())
                .orElseThrow(() -> new IllegalArgumentException("Not a participant of this party"));

        if (participant.getStatus() == ParticipantStatus.REMOVED) {
            throw new ForbiddenException("You cannot cancel membership if you were removed");
        }

        participant.cancel();
        return participantRepository.save(participant);
    }

    // --- Dashboard / Organizer APIs ---

    @Transactional(readOnly = true)
    public List<PartyEvent> listDashboardParties(Long accountId) {
        Account user = getAccount(accountId);
        if (user.isPlatformAdmin()) {
            return partyEventRepository.findAll();
        }

        List<PartyOrganizerGroupMembership> memberships = groupMembershipRepository.findByAccountId(user.getId());
        Set<Long> groupIds = new HashSet<>();
        for (PartyOrganizerGroupMembership m : memberships) {
            groupIds.add(m.getPartyOrganizerGroup().getId());
        }

        return partyEventRepository.findAll().stream()
                .filter(party -> groupIds.contains(party.getOrganizerGroup().getId()))
                .toList();
    }

    @Transactional
    public PartyEvent createParty(Long accountId, CreatePartyCommand command) {
        Account user = getAccount(accountId);
        PartyOrganizerGroup group = organizerGroupRepository.findById(command.organizerGroupId())
                .orElseThrow(() -> new IllegalArgumentException("Organizer group not found"));

        if (!canCreateParty(user, group)) {
            throw new ForbiddenException("You do not have permission to create parties for this group");
        }

        PartyEvent party = PartyEvent.builder()
                .title(command.title())
                .description(command.description())
                .activityType(command.activityType())
                .startsAt(command.startsAt())
                .endsAt(command.endsAt())
                .locationName(command.locationName())
                .locationAddress(command.locationAddress())
                .capacity(command.capacity())
                .kusbfAssociated(normalizeKusbfAssociated(command.kusbfAssociated()))
                .status(PartyStatus.DRAFT)
                .visibilityType(command.visibilityType())
                .joinPolicy(command.joinPolicy())
                .createdByUserId(user.getId())
                .organizerGroup(group)
                .build();

        PartyEvent saved = partyEventRepository.save(party);

        saveAllowedCrews(saved, command.allowedCrewIds(), normalizeKusbfAssociated(command.kusbfAssociated()));
        return saved;
    }

    private void saveAllowedCrews(PartyEvent saved, List<Long> allowedCrewIds, Boolean kusbfAssociated) {
        if (allowedCrewIds != null) {
            for (Long crewId : allowedCrewIds) {
                CoreCrew crew = crewRepository.findById(crewId)
                        .orElseThrow(() -> new IllegalArgumentException("Crew not found: " + crewId));
                if (Boolean.TRUE.equals(kusbfAssociated) && !crew.isKusbfAssociated()) {
                    throw new IllegalArgumentException("KUSBF parties can only allow KUSBF crews");
                }
                allowedCrewRepository.save(PartyEventAllowedCrew.builder()
                        .partyEvent(saved)
                        .crew(crew)
                        .build());
            }
        }
    }

    @Transactional(readOnly = true)
    public PartyEvent getPartyDashboard(Long accountId, Long partyId) {
        Account user = getAccount(accountId);
        PartyEvent party = partyEventRepository.findById(partyId)
                .orElseThrow(() -> new ResourceNotFoundException("Party not found"));

        if (!canViewPartyDashboard(user, party)) {
            throw new ForbiddenException("You do not have permission to view this party dashboard");
        }

        return party;
    }

    @Transactional
    public PartyEvent updateParty(Long accountId, Long partyId, UpdatePartyCommand command) {
        Account user = getAccount(accountId);
        PartyEvent party = partyEventRepository.findById(partyId)
                .orElseThrow(() -> new ResourceNotFoundException("Party not found"));

        if (!canEditParty(user, party)) {
            throw new ForbiddenException("You do not have permission to edit this party");
        }

        PartyOrganizerGroup group = party.getOrganizerGroup();
        if (command.organizerGroupId() != null && !command.organizerGroupId().equals(group.getId())) {
            group = organizerGroupRepository.findById(command.organizerGroupId())
                    .orElseThrow(() -> new IllegalArgumentException("Organizer group not found"));
            if (!canCreateParty(user, group)) {
                throw new ForbiddenException("You do not have permission to transfer party to this group");
            }
        }

        party.update(
                command.title(),
                command.description(),
                command.activityType(),
                command.startsAt(),
                command.endsAt(),
                command.locationName(),
                command.locationAddress(),
                command.capacity(),
                normalizeKusbfAssociated(command.kusbfAssociated()),
                command.visibilityType(),
                command.joinPolicy(),
                group
        );

        if (command.status() != null) {
            party.setStatus(command.status());
        }

        PartyEvent saved = partyEventRepository.save(party);

        // Update allowed crews
        allowedCrewRepository.deleteByPartyEventId(party.getId());
        saveAllowedCrews(saved, command.allowedCrewIds(), normalizeKusbfAssociated(command.kusbfAssociated()));

        return saved;
    }

    @Transactional
    public void deleteParty(Long accountId, Long partyId) {
        Account user = getAccount(accountId);
        PartyEvent party = partyEventRepository.findById(partyId)
                .orElseThrow(() -> new ResourceNotFoundException("Party not found"));

        if (!canDeleteParty(user, party)) {
            throw new ForbiddenException("You do not have permission to delete this party");
        }

        partyEventRepository.delete(party);
    }

    @Transactional(readOnly = true)
    public List<PartyParticipant> listParticipants(Long accountId, Long partyId) {
        Account user = getAccount(accountId);
        PartyEvent party = partyEventRepository.findById(partyId)
                .orElseThrow(() -> new ResourceNotFoundException("Party not found"));

        if (!canViewPartyDashboard(user, party)) {
            throw new ForbiddenException("You do not have permission to view participants");
        }

        return participantRepository.findByPartyEventId(partyId);
    }

    @Transactional
    public PartyParticipant updateParticipantStatus(Long accountId, Long partyId, Long targetUserId, ParticipantStatus newStatus) {
        Account user = getAccount(accountId);
        PartyEvent party = partyEventRepository.findById(partyId)
                .orElseThrow(() -> new ResourceNotFoundException("Party not found"));

        if (!canEditParty(user, party)) {
            throw new ForbiddenException("You do not have permission to manage participants");
        }

        PartyParticipant participant = participantRepository.findByPartyEventIdAndAccountId(partyId, targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Participant not found"));

        participant.setStatus(newStatus);
        if (newStatus == ParticipantStatus.CANCELLED) {
            participant.setCancelledAt(LocalDateTime.now());
        } else {
            participant.setCancelledAt(null);
        }

        return participantRepository.save(participant);
    }

    // --- Organizer Group Management APIs ---

    @Transactional(readOnly = true)
    public List<PartyOrganizerGroup> listOrganizerGroups(Long accountId) {
        Account user = getAccount(accountId);
        if (user.isPlatformAdmin()) {
            return organizerGroupRepository.findAll();
        }

        return groupMembershipRepository.findByAccountId(user.getId()).stream()
                .map(PartyOrganizerGroupMembership::getPartyOrganizerGroup)
                .toList();
    }

    @Transactional(readOnly = true)
    public PartyOrganizerGroup getOrganizerGroup(Long accountId, Long groupId) {
        Account user = getAccount(accountId);
        PartyOrganizerGroup group = organizerGroupRepository.findById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Organizer group not found"));

        if (!user.isPlatformAdmin() && !groupMembershipRepository.existsByPartyOrganizerGroupIdAndAccountId(groupId, user.getId())) {
            throw new ForbiddenException("You do not belong to this organizer group");
        }

        return group;
    }

    @Transactional(readOnly = true)
    public List<PartyOrganizerGroupMembership> getGroupMembers(Long accountId, Long groupId) {
        Account user = getAccount(accountId);
        if (!user.isPlatformAdmin() && !groupMembershipRepository.existsByPartyOrganizerGroupIdAndAccountId(groupId, user.getId())) {
            throw new ForbiddenException("You do not have permission to view members");
        }

        return groupMembershipRepository.findByPartyOrganizerGroupId(groupId);
    }

    @Transactional
    public PartyOrganizerGroupMembership addGroupMember(Long accountId, Long groupId, Long targetAccountId, PartyOrganizerGroupRole role) {
        Account user = getAccount(accountId);
        PartyOrganizerGroup group = organizerGroupRepository.findById(groupId)
                .orElseThrow(() -> new ResourceNotFoundException("Organizer group not found"));

        boolean isAuthorized = user.isPlatformAdmin() || groupMembershipRepository.existsByPartyOrganizerGroupIdAndAccountIdAndRoleIn(
                groupId,
                user.getId(),
                List.of(PartyOrganizerGroupRole.OWNER)
        );

        if (!isAuthorized) {
            throw new ForbiddenException("Only group OWNER or platform admin can add members");
        }

        Account targetAccount = getAccount(targetAccountId);

        PartyOrganizerGroupMembership existing = groupMembershipRepository.findByPartyOrganizerGroupIdAndAccountId(groupId, targetAccountId)
                .orElse(null);

        if (existing != null) {
            existing.setRole(role);
            return groupMembershipRepository.save(existing);
        }

        PartyOrganizerGroupMembership membership = PartyOrganizerGroupMembership.builder()
                .partyOrganizerGroup(group)
                .account(targetAccount)
                .role(role)
                .build();

        return groupMembershipRepository.save(membership);
    }

    @Transactional
    public void deleteGroupMember(Long accountId, Long groupId, Long targetAccountId) {
        Account user = getAccount(accountId);
        if (!user.isPlatformAdmin() && !groupMembershipRepository.existsByPartyOrganizerGroupIdAndAccountIdAndRoleIn(
                groupId,
                user.getId(),
                List.of(PartyOrganizerGroupRole.OWNER)
        )) {
            throw new ForbiddenException("Only group OWNER or platform admin can remove members");
        }

        PartyOrganizerGroupMembership membership = groupMembershipRepository.findByPartyOrganizerGroupIdAndAccountId(groupId, targetAccountId)
                .orElseThrow(() -> new ResourceNotFoundException("Membership not found"));

        // Keep at least one OWNER if not platform admin
        if (membership.getRole() == PartyOrganizerGroupRole.OWNER && !user.isPlatformAdmin()) {
            long ownerCount = groupMembershipRepository.findByPartyOrganizerGroupId(groupId).stream()
                    .filter(m -> m.getRole() == PartyOrganizerGroupRole.OWNER)
                    .count();
            if (ownerCount <= 1) {
                throw new IllegalStateException("Cannot remove the last OWNER of the group");
            }
        }

        groupMembershipRepository.delete(membership);
    }

    @Transactional(readOnly = true)
    public Long getJoinedCount(Long partyId) {
        return participantRepository.countByPartyEventIdAndStatus(partyId, ParticipantStatus.JOINED);
    }

    @Transactional(readOnly = true)
    public ParticipantStatus getCurrentUserStatus(Long partyId, Long accountId) {
        if (accountId == null) return null;
        return participantRepository.findByPartyEventIdAndAccountId(partyId, accountId)
                .map(PartyParticipant::getStatus)
                .orElse(null);
    }

    // --- Private Lookup Helpers ---

    private Account getAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
    }

    private boolean meetsPartyUserTypeRequirements(Account user, PartyEvent party) {
        if (!party.isKusbfAssociated()) {
            return true;
        }
        return user.getUserType() == AccountType.KUSBF
                && crewMembershipRepository.existsByAccountAndStatusAndCrew_KusbfAssociated(
                user,
                CrewMembershipStatus.ACTIVE,
                true
        );
    }

    private boolean normalizeKusbfAssociated(Boolean kusbfAssociated) {
        return kusbfAssociated == null || kusbfAssociated;
    }

    // --- Command Records ---

    public record CreatePartyCommand(
            String title,
            String description,
            String activityType,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            String locationName,
            String locationAddress,
            Integer capacity,
            Boolean kusbfAssociated,
            VisibilityType visibilityType,
            JoinPolicy joinPolicy,
            Long organizerGroupId,
            List<Long> allowedCrewIds
    ) {}

    public record UpdatePartyCommand(
            String title,
            String description,
            String activityType,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            String locationName,
            String locationAddress,
            Integer capacity,
            Boolean kusbfAssociated,
            VisibilityType visibilityType,
            JoinPolicy joinPolicy,
            Long organizerGroupId,
            PartyStatus status,
            List<Long> allowedCrewIds
    ) {}
}
