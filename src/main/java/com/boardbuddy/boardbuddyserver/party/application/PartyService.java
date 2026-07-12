package com.boardbuddy.boardbuddyserver.party.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountType;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.party.domain.JoinPolicy;
import com.boardbuddy.boardbuddyserver.party.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyPlanningMode;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEventAllowedCrew;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroup;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupCrew;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.party.domain.PartyParticipant;
import com.boardbuddy.boardbuddyserver.party.domain.PartyStatus;
import com.boardbuddy.boardbuddyserver.party.domain.VisibilityType;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyEventAllowedCrewRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyEventRepository;
import com.boardbuddy.boardbuddyserver.party.infrastructure.PartyParticipantRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class PartyService {

    private final AccountRepository accountRepository;
    private final CrewMembershipRepository crewMembershipRepository;
    private final OrganizerGroupService organizerGroupService;
    private final PartyEventRepository partyEventRepository;
    private final PartyParticipantRepository participantRepository;
    private final PartyEventAllowedCrewRepository allowedCrewRepository;

    // --- Permission Check Helpers ---

    public boolean canCreateParty(Account user, PartyOrganizerGroup group) {
        return organizerGroupService.canManageParties(user, group.getId());
    }

    public boolean canEditParty(Account user, PartyEvent party) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        return organizerGroupService.canManageParties(user, party.getOrganizerGroup().getId());
    }

    public boolean canDeleteParty(Account user, PartyEvent party) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        return organizerGroupService.canManageParties(user, party.getOrganizerGroup().getId());
    }

    public boolean canViewPartyDashboard(Account user, PartyEvent party) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        return organizerGroupService.isMember(user, party.getOrganizerGroup().getId());
    }

    public boolean canViewParty(Account user, PartyEvent party) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        // Organizer group members can view the party
        if (organizerGroupService.isMember(user, party.getOrganizerGroup().getId())) {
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
        if (isCrewLimitReached(user, party)) {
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
        PartyEvent party = partyEventRepository.findByIdForUpdate(partyId)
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

        if (targetStatus == ParticipantStatus.JOINED) {
            validateCrewCapacity(user, party);
        }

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

        List<PartyOrganizerGroupMembership> memberships = organizerGroupService.membershipsFor(user);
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
        PartyOrganizerGroup group = organizerGroupService.requireGroup(command.organizerGroupId());

        if (!canCreateParty(user, group)) {
            throw new ForbiddenException("You do not have permission to create parties for this group");
        }

        PartyEvent party = PartyEvent.builder()
                .title(command.title())
                .description(command.description())
                .activityType(command.activityType())
                .planningMode(normalizePlanningMode(command.planningMode()))
                .startsAt(command.startsAt())
                .endsAt(command.endsAt())
                .locationName(command.locationName())
                .locationAddress(command.locationAddress())
                .capacity(command.capacity())
                .crewMemberLimit(validateCrewMemberLimit(command.crewMemberLimit(), command.capacity(), command.visibilityType()))
                .kusbfAssociated(normalizeKusbfAssociated(command.kusbfAssociated()))
                .status(PartyStatus.DRAFT)
                .visibilityType(command.visibilityType())
                .joinPolicy(command.joinPolicy())
                .createdByUserId(user.getId())
                .organizerGroup(group)
                .build();

        PartyEvent saved = partyEventRepository.save(party);

        saveOrganizerGroupCrewSnapshot(saved, group, command.visibilityType(), normalizeKusbfAssociated(command.kusbfAssociated()));
        return saved;
    }

    private void saveOrganizerGroupCrewSnapshot(
            PartyEvent party,
            PartyOrganizerGroup group,
            VisibilityType visibilityType,
            Boolean kusbfAssociated
    ) {
        if (visibilityType != VisibilityType.CREW_LIMITED) {
            return;
        }
        List<PartyOrganizerGroupCrew> groupCrews = organizerGroupService.getCrewSnapshot(group.getId());
        if (groupCrews.isEmpty()) {
            throw new IllegalStateException("Crew-limited parties require at least one organizer group crew");
        }
        for (PartyOrganizerGroupCrew groupCrew : groupCrews) {
            CoreCrew crew = groupCrew.getCrew();
            if (Boolean.TRUE.equals(kusbfAssociated) && !crew.isKusbfAssociated()) {
                throw new IllegalArgumentException("KUSBF parties can only allow KUSBF crews");
            }
            allowedCrewRepository.save(PartyEventAllowedCrew.builder()
                    .partyEvent(party)
                    .crew(crew)
                    .build());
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
            group = organizerGroupService.requireGroup(command.organizerGroupId());
            if (!canCreateParty(user, group)) {
                throw new ForbiddenException("You do not have permission to transfer party to this group");
            }
        }

        party.update(
                command.title(),
                command.description(),
                command.activityType(),
                command.planningMode() == null ? party.getPlanningMode() : command.planningMode(),
                command.startsAt(),
                command.endsAt(),
                command.locationName(),
                command.locationAddress(),
                command.capacity(),
                validateCrewMemberLimit(command.crewMemberLimit(), command.capacity(), command.visibilityType()),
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
        saveOrganizerGroupCrewSnapshot(saved, group, command.visibilityType(), normalizeKusbfAssociated(command.kusbfAssociated()));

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
        PartyEvent party = partyEventRepository.findByIdForUpdate(partyId)
                .orElseThrow(() -> new ResourceNotFoundException("Party not found"));

        if (!canEditParty(user, party)) {
            throw new ForbiddenException("You do not have permission to manage participants");
        }

        PartyParticipant participant = participantRepository.findByPartyEventIdAndAccountId(partyId, targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Participant not found"));

        if (newStatus == ParticipantStatus.JOINED && participant.getStatus() != ParticipantStatus.JOINED) {
            long joinedCount = participantRepository.countByPartyEventIdAndStatus(partyId, ParticipantStatus.JOINED);
            if (joinedCount >= party.getCapacity()) {
                throw new IllegalStateException("Party capacity exceeded");
            }
            validateCrewCapacity(participant.getAccount(), party);
        }

        participant.setStatus(newStatus);
        if (newStatus == ParticipantStatus.CANCELLED) {
            participant.setCancelledAt(LocalDateTime.now());
        } else {
            participant.setCancelledAt(null);
        }

        return participantRepository.save(participant);
    }

    @Transactional
    public PartyParticipant updateParticipantManagementDetails(
            Long accountId,
            Long partyId,
            Long targetUserId,
            PaymentStatus paymentStatus,
            String managerMemo
    ) {
        Account user = getAccount(accountId);
        PartyEvent party = partyEventRepository.findById(partyId)
                .orElseThrow(() -> new ResourceNotFoundException("Party not found"));

        if (!canEditParty(user, party)) {
            throw new ForbiddenException("You do not have permission to manage participants");
        }

        PartyParticipant participant = participantRepository.findByPartyEventIdAndAccountId(partyId, targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Participant not found"));
        participant.updateManagementDetails(paymentStatus, managerMemo);
        return participantRepository.save(participant);
    }

    @Transactional(readOnly = true)
    public PartyEvent getChatAccess(Long accountId, Long partyId) {
        Account user = getAccount(accountId);
        PartyEvent party = partyEventRepository.findById(partyId)
                .orElseThrow(() -> new ResourceNotFoundException("Party not found"));
        boolean joined = participantRepository.existsByPartyEventIdAndAccountIdAndStatus(
                partyId, accountId, ParticipantStatus.JOINED
        );
        if (!joined && !canViewPartyDashboard(user, party)) {
            throw new ForbiddenException("Chat access is available only to joined participants");
        }
        return party;
    }

    @Transactional
    public PartyEvent updateChatAccess(
            Long accountId,
            Long partyId,
            String chatUrl,
            String chatPasscode,
            String chatInstructions
    ) {
        Account user = getAccount(accountId);
        PartyEvent party = partyEventRepository.findById(partyId)
                .orElseThrow(() -> new ResourceNotFoundException("Party not found"));
        if (!canEditParty(user, party)) {
            throw new ForbiddenException("You do not have permission to edit chat access");
        }

        String normalizedUrl = normalizeOptionalText(chatUrl);
        if (normalizedUrl == null) {
            party.updateChatAccess(null, null, null);
        } else {
            validateExternalChatUrl(normalizedUrl);
            party.updateChatAccess(
                    normalizedUrl,
                    normalizeOptionalText(chatPasscode),
                    normalizeOptionalText(chatInstructions)
            );
        }
        return partyEventRepository.save(party);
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
                && crewMembershipRepository.findByAccountAndStatus(user, CrewMembershipStatus.ACTIVE)
                .map(membership -> membership.getCrew().isKusbfAssociated())
                .orElse(false);
    }

    private boolean normalizeKusbfAssociated(Boolean kusbfAssociated) {
        return kusbfAssociated == null || kusbfAssociated;
    }

    private PartyPlanningMode normalizePlanningMode(PartyPlanningMode planningMode) {
        return planningMode == null ? PartyPlanningMode.MANAGER_PLANNED : planningMode;
    }

    private String normalizeOptionalText(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private void validateExternalChatUrl(String chatUrl) {
        try {
            URI uri = new URI(chatUrl);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
                throw new IllegalArgumentException("Chat URL must be a valid HTTPS URL");
            }
        } catch (URISyntaxException exception) {
            throw new IllegalArgumentException("Chat URL must be a valid HTTPS URL");
        }
    }

    private Integer validateCrewMemberLimit(Integer crewMemberLimit, Integer capacity, VisibilityType visibilityType) {
        if (crewMemberLimit == null) {
            return null;
        }
        if (visibilityType != VisibilityType.PUBLIC && visibilityType != VisibilityType.CREW_LIMITED) {
            throw new IllegalArgumentException("Crew member limit is only available for public or crew-limited parties");
        }
        if (crewMemberLimit < 1 || crewMemberLimit > capacity) {
            throw new IllegalArgumentException("Crew member limit must be between 1 and party capacity");
        }
        return crewMemberLimit;
    }

    private void validateCrewCapacity(Account user, PartyEvent party) {
        if (isCrewLimitReached(user, party)) {
            throw new IllegalStateException("Crew member limit exceeded");
        }
    }

    private boolean isCrewLimitReached(Account user, PartyEvent party) {
        if (party.getCrewMemberLimit() == null) {
            return false;
        }
        CrewMembership membership = crewMembershipRepository
                .findByAccountAndStatus(user, CrewMembershipStatus.ACTIVE)
                .orElse(null);
        if (membership == null) {
            return false;
        }
        long joinedFromCrew = participantRepository.countJoinedByPartyEventIdAndCrewId(
                party.getId(),
                membership.getCrew().getId(),
                ParticipantStatus.JOINED
        );
        return joinedFromCrew >= party.getCrewMemberLimit();
    }

    // --- Command Records ---

    public record CreatePartyCommand(
            String title,
            String description,
            String activityType,
            PartyPlanningMode planningMode,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            String locationName,
            String locationAddress,
            Integer capacity,
            Integer crewMemberLimit,
            Boolean kusbfAssociated,
            VisibilityType visibilityType,
            JoinPolicy joinPolicy,
            Long organizerGroupId
    ) {}

    public record UpdatePartyCommand(
            String title,
            String description,
            String activityType,
            PartyPlanningMode planningMode,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            String locationName,
            String locationAddress,
            Integer capacity,
            Integer crewMemberLimit,
            Boolean kusbfAssociated,
            VisibilityType visibilityType,
            JoinPolicy joinPolicy,
            Long organizerGroupId,
            PartyStatus status
    ) {}
}
