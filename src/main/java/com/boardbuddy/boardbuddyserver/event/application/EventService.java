package com.boardbuddy.boardbuddyserver.event.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException;
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy;
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.event.domain.EventPlanningMode;
import com.boardbuddy.boardbuddyserver.event.domain.Event;
import com.boardbuddy.boardbuddyserver.event.domain.EventAllowedCrew;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupCrew;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant;
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus;
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventAllowedCrewRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class EventService {

    private final Clock clock;
    private final AccountRepository accountRepository;
    private final CrewMembershipRepository crewMembershipRepository;
    private final OrganizerGroupService organizerGroupService;
    private final EventRepository eventRepository;
    private final EventParticipantRepository participantRepository;
    private final EventAllowedCrewRepository allowedCrewRepository;
    private final EventParticipantConsentRepository participantConsentRepository;
    private final EventConsentService consentService;

    // --- Permission Check Helpers ---

    public boolean canCreateEvent(Account user, EventOrganizerGroup group) {
        return organizerGroupService.canManageParties(user, group.getId());
    }

    public boolean canEditEvent(Account user, Event event) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        return organizerGroupService.canManageParties(user, event.getOrganizerGroup().getId());
    }

    public boolean canDeleteEvent(Account user, Event event) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        return organizerGroupService.canManageParties(user, event.getOrganizerGroup().getId());
    }

    public boolean canViewEventDashboard(Account user, Event event) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        return organizerGroupService.isMember(user, event.getOrganizerGroup().getId());
    }

    public boolean canViewEvent(Account user, Event event) {
        if (user.isPlatformAdmin()) {
            return true;
        }
        // Organizer group members can view the event
        if (organizerGroupService.isMember(user, event.getOrganizerGroup().getId())) {
            return true;
        }
        // Active participants can view
        if (participantRepository.existsByEventIdAndAccountIdAndStatusIn(
                event.getId(),
                user.getId(),
                List.of(
                        ParticipantStatus.JOINED,
                        ParticipantStatus.PENDING,
                        ParticipantStatus.CONSENT_PENDING,
                        ParticipantStatus.CANCELLED
                )
        )) {
            return true;
        }
        if (event.getVisibilityType() == VisibilityType.PUBLIC) {
            return true;
        }
        if (event.getVisibilityType() == VisibilityType.LINK_ONLY) {
            return true;
        }
        if (event.getVisibilityType() == VisibilityType.CREW_LIMITED) {
            List<EventAllowedCrew> allowedCrews = allowedCrewRepository.findByEventId(event.getId());
            for (EventAllowedCrew allowed : allowedCrews) {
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

    public boolean canJoinEvent(Account user, Event event) {
        if (event.getStatus() != EventStatus.OPEN) {
            return false;
        }
        if (isBeforeApplicationStart(event)) {
            return false;
        }
        if (isAfterPaymentDeadline(event)) {
            return false;
        }
        if (!meetsEventCrewRequirements(user, event)) {
            return false;
        }
        if (!canViewEvent(user, event)) {
            return false;
        }
        long occupiedCount = participantRepository.countCapacityOccupyingByEventId(event.getId());
        if (occupiedCount >= event.getCapacity()) {
            return false;
        }
        if (isCrewLimitReached(user, event)) {
            return false;
        }
        if (participantRepository.existsByEventIdAndAccountIdAndStatus(
                event.getId(),
                user.getId(),
                ParticipantStatus.REMOVED
        )) {
            return false;
        }
        if (event.getJoinPolicy() == JoinPolicy.INVITE_ONLY) {
            return participantRepository.existsByEventIdAndAccountIdAndStatus(
                    event.getId(),
                    user.getId(),
                    ParticipantStatus.PENDING
            );
        }
        return true;
    }

    // --- User-Facing APIs ---

    @Transactional(readOnly = true)
    public List<Event> listViewableParties(Long accountId) {
        Account user = getAccount(accountId);
        return eventRepository.findAll().stream()
                .filter(event -> canViewEvent(user, event))
                .toList();
    }

    @Transactional(readOnly = true)
    public Event getEvent(Long accountId, Long eventId) {
        Account user = getAccount(accountId);
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));
        if (!canViewEvent(user, event)) {
            throw new ResourceNotFoundException("Event not found"); // Visibility-safe 404
        }
        return event;
    }

    @Transactional
    public EventParticipant joinEvent(Long accountId, Long eventId) {
        Account user = getAccount(accountId);
        Event event = eventRepository.findByIdForUpdate(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));

        if (!canViewEvent(user, event)) {
            throw new ResourceNotFoundException("Event not found"); // Visibility-safe 404
        }

        if (!meetsEventCrewRequirements(user, event)) {
            throw new ForbiddenException("KUSBF event requires membership in an active KUSBF-associated crew");
        }

        if (event.getStatus() != EventStatus.OPEN) {
            throw new IllegalStateException("Closed event cannot be joined");
        }

        if (isBeforeApplicationStart(event)) {
            throw new IllegalStateException("Event applications have not opened yet");
        }
        if (isAfterPaymentDeadline(event)) {
            throw new IllegalStateException("The payment deadline for this event has passed");
        }

        EventParticipant existing = participantRepository.findByEventIdAndAccountId(event.getId(), user.getId())
                .orElse(null);
        boolean alreadyOccupiesCapacity = existing != null
                && (existing.getStatus() == ParticipantStatus.JOINED
                || (existing.getStatus() == ParticipantStatus.CONSENT_PENDING
                && existing.getConsentTargetStatus() == ParticipantStatus.JOINED));
        long occupiedCount = participantRepository.countCapacityOccupyingByEventId(event.getId());
        if (!alreadyOccupiesCapacity && occupiedCount >= event.getCapacity()) {
            throw new IllegalStateException("Event capacity exceeded");
        }

        if (participantRepository.existsByEventIdAndAccountIdAndStatus(
                event.getId(),
                user.getId(),
                ParticipantStatus.REMOVED
        )) {
            throw new ForbiddenException("You have been removed from this event");
        }

        ParticipantStatus targetStatus = event.getJoinPolicy() == JoinPolicy.APPROVAL_REQUIRED
                ? ParticipantStatus.PENDING
                : ParticipantStatus.JOINED;

        if (targetStatus == ParticipantStatus.JOINED) {
            validateCrewCapacity(user, event);
        }

        if (event.getJoinPolicy() == JoinPolicy.INVITE_ONLY) {
            EventParticipant invite = participantRepository.findByEventIdAndAccountIdAndStatus(
                    event.getId(),
                    user.getId(),
                    ParticipantStatus.PENDING
            ).orElseThrow(() -> new ForbiddenException("Invite required to join this event"));
            if (!consentService.prepareForConsent(event, invite, ParticipantStatus.JOINED)) {
                invite.setStatus(ParticipantStatus.JOINED);
                invite.initializePaymentStatus(event.isPaymentRequired());
            }
            return participantRepository.save(invite);
        }

        if (existing != null) {
            if (existing.getStatus() == ParticipantStatus.JOINED
                    || existing.getStatus() == ParticipantStatus.PENDING
                    || existing.getStatus() == ParticipantStatus.CONSENT_PENDING) {
                return existing; // Already joined/pending
            }
            existing.setStatus(targetStatus);
            existing.setCancelledAt(null);
            boolean awaitingConsent = consentService.prepareForConsent(event, existing, targetStatus);
            if (!awaitingConsent && targetStatus == ParticipantStatus.JOINED) {
                existing.initializePaymentStatus(event.isPaymentRequired());
            }
            return participantRepository.save(existing);
        }

        EventParticipant participant = EventParticipant.builder()
                .event(event)
                .account(user)
                .status(targetStatus)
                .joinedAt(LocalDateTime.now(clock))
                .build();

        boolean awaitingConsent = consentService.prepareForConsent(event, participant, targetStatus);
        if (!awaitingConsent && targetStatus == ParticipantStatus.JOINED) {
            participant.initializePaymentStatus(event.isPaymentRequired());
        }
        return participantRepository.save(participant);
    }

    @Transactional
    public EventParticipant cancelParticipation(Long accountId, Long eventId) {
        Account user = getAccount(accountId);
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));

        if (!canViewEvent(user, event)) {
            throw new ResourceNotFoundException("Event not found");
        }

        EventParticipant participant = participantRepository.findByEventIdAndAccountId(event.getId(), user.getId())
                .orElseThrow(() -> new IllegalArgumentException("Not a participant of this event"));

        if (participant.getStatus() == ParticipantStatus.REMOVED) {
            throw new ForbiddenException("You cannot cancel membership if you were removed");
        }

        participant.cancel();
        consentService.discardDrafts(participant.getId());
        return participantRepository.save(participant);
    }

    // --- Dashboard / Organizer APIs ---

    @Transactional(readOnly = true)
    public List<Event> listDashboardParties(Long accountId) {
        Account user = getAccount(accountId);
        if (user.isPlatformAdmin()) {
            return eventRepository.findAll();
        }

        List<EventOrganizerGroupMembership> memberships = organizerGroupService.membershipsFor(user);
        Set<Long> groupIds = new HashSet<>();
        for (EventOrganizerGroupMembership m : memberships) {
            groupIds.add(m.getEventOrganizerGroup().getId());
        }

        return eventRepository.findAll().stream()
                .filter(event -> groupIds.contains(event.getOrganizerGroup().getId()))
                .toList();
    }

    @Transactional
    public Event createEvent(Long accountId, CreateEventCommand command) {
        Account user = getAccount(accountId);
        EventOrganizerGroup group = organizerGroupService.requireGroup(command.organizerGroupId());

        if (!canCreateEvent(user, group)) {
            throw new ForbiddenException("You do not have permission to create parties for this group");
        }

        Event event = Event.builder()
                .title(command.title())
                .description(command.description())
                .activityType(command.activityType())
                .planningMode(normalizePlanningMode(command.planningMode()))
                .applicationStartsAt(validateApplicationStartsAt(command.applicationStartsAt(), command.startsAt()))
                .startsAt(command.startsAt())
                .endsAt(command.endsAt())
                .locationName(command.locationName())
                .locationAddress(command.locationAddress())
                .capacity(command.capacity())
                .crewMemberLimit(validateCrewMemberLimit(command.crewMemberLimit(), command.capacity(), command.visibilityType()))
                .kusbfAssociated(normalizeKusbfAssociated(command.kusbfAssociated()))
                .status(EventStatus.DRAFT)
                .visibilityType(command.visibilityType())
                .joinPolicy(command.joinPolicy())
                .createdByUserId(user.getId())
                .organizerGroup(group)
                .build();

        Event saved = eventRepository.save(event);

        saveOrganizerGroupCrewSnapshot(saved, group, command.visibilityType(), normalizeKusbfAssociated(command.kusbfAssociated()));
        return saved;
    }

    private void saveOrganizerGroupCrewSnapshot(
            Event event,
            EventOrganizerGroup group,
            VisibilityType visibilityType,
            Boolean kusbfAssociated
    ) {
        if (visibilityType != VisibilityType.CREW_LIMITED) {
            return;
        }
        List<EventOrganizerGroupCrew> groupCrews = organizerGroupService.getCrewSnapshot(group.getId());
        if (groupCrews.isEmpty()) {
            throw new IllegalStateException("Crew-limited parties require at least one organizer group crew");
        }
        for (EventOrganizerGroupCrew groupCrew : groupCrews) {
            CoreCrew crew = groupCrew.getCrew();
            if (Boolean.TRUE.equals(kusbfAssociated) && !crew.isKusbfAssociated()) {
                throw new IllegalArgumentException("KUSBF parties can only allow KUSBF crews");
            }
            allowedCrewRepository.save(EventAllowedCrew.builder()
                    .event(event)
                    .crew(crew)
                    .build());
        }
    }

    @Transactional(readOnly = true)
    public Event getEventDashboard(Long accountId, Long eventId) {
        Account user = getAccount(accountId);
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));

        if (!canViewEventDashboard(user, event)) {
            throw new ForbiddenException("You do not have permission to view this event dashboard");
        }

        return event;
    }

    @Transactional
    public Event updateEvent(Long accountId, Long eventId, UpdateEventCommand command) {
        Account user = getAccount(accountId);
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));

        if (!canEditEvent(user, event)) {
            throw new ForbiddenException("You do not have permission to edit this event");
        }

        if (command.isStatusOnly()) {
            event.setStatus(command.status());
            return eventRepository.save(event);
        }
        if (command.title() == null || command.title().isBlank()
                || command.startsAt() == null
                || command.capacity() == null
                || command.visibilityType() == null
                || command.joinPolicy() == null) {
            throw new IllegalArgumentException(
                    "Title, start time, capacity, visibility type, and join policy are required when editing an event"
            );
        }

        EventOrganizerGroup group = event.getOrganizerGroup();
        if (command.organizerGroupId() != null && !command.organizerGroupId().equals(group.getId())) {
            group = organizerGroupService.requireGroup(command.organizerGroupId());
            if (!canCreateEvent(user, group)) {
                throw new ForbiddenException("You do not have permission to transfer event to this group");
            }
        }

        event.update(
                command.title(),
                command.description(),
                command.activityType(),
                command.planningMode() == null ? event.getPlanningMode() : command.planningMode(),
                validateApplicationStartsAt(command.applicationStartsAt(), command.startsAt()),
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
            event.setStatus(command.status());
        }

        Event saved = eventRepository.save(event);

        // Update allowed crews
        allowedCrewRepository.deleteByEventId(event.getId());
        saveOrganizerGroupCrewSnapshot(saved, group, command.visibilityType(), normalizeKusbfAssociated(command.kusbfAssociated()));

        return saved;
    }

    @Transactional
    public void deleteEvent(Long accountId, Long eventId) {
        Account user = getAccount(accountId);
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));

        if (!canDeleteEvent(user, event)) {
            throw new ForbiddenException("You do not have permission to delete this event");
        }
        if (participantConsentRepository.existsByConsentItemEventId(eventId)) {
            throw new IllegalStateException(
                    "Events with consent evidence cannot be deleted; close or archive the event instead"
            );
        }

        eventRepository.delete(event);
    }

    @Transactional(readOnly = true)
    public List<EventParticipant> listParticipants(Long accountId, Long eventId) {
        Account user = getAccount(accountId);
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));

        if (!canViewEventDashboard(user, event)) {
            throw new ForbiddenException("You do not have permission to view participants");
        }

        return participantRepository.findByEventId(eventId);
    }

    @Transactional
    public EventParticipant updateParticipantStatus(Long accountId, Long eventId, Long targetUserId, ParticipantStatus newStatus) {
        Account user = getAccount(accountId);
        Event event = eventRepository.findByIdForUpdate(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));

        if (!canEditEvent(user, event)) {
            throw new ForbiddenException("You do not have permission to manage participants");
        }

        EventParticipant participant = participantRepository.findByEventIdAndAccountId(eventId, targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Participant not found"));

        if (newStatus == ParticipantStatus.JOINED
                && participant.getConsentCompletedAt() == null
                && consentService.hasConsentItems(eventId)) {
            throw new IllegalStateException("Participant must complete required event consents before joining");
        }

        if (newStatus == ParticipantStatus.JOINED && participant.getStatus() != ParticipantStatus.JOINED) {
            long occupiedCount = participantRepository.countCapacityOccupyingByEventId(eventId);
            if (occupiedCount >= event.getCapacity()) {
                throw new IllegalStateException("Event capacity exceeded");
            }
            validateCrewCapacity(participant.getAccount(), event);
        }

        participant.setStatus(newStatus);
        if (newStatus == ParticipantStatus.JOINED) {
            participant.initializePaymentStatus(event.isPaymentRequired());
        }
        if (newStatus == ParticipantStatus.CANCELLED) {
            participant.setCancelledAt(LocalDateTime.now(clock));
        } else {
            participant.setCancelledAt(null);
        }

        return participantRepository.save(participant);
    }

    @Transactional
    public EventParticipant updateParticipantManagementDetails(
            Long accountId,
            Long eventId,
            Long targetUserId,
            PaymentStatus paymentStatus,
            String managerMemo
    ) {
        Account user = getAccount(accountId);
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));

        if (!canEditEvent(user, event)) {
            throw new ForbiddenException("You do not have permission to manage participants");
        }

        EventParticipant participant = participantRepository.findByEventIdAndAccountId(eventId, targetUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Participant not found"));
        participant.updateManagementDetails(paymentStatus, managerMemo);
        return participantRepository.save(participant);
    }

    @Transactional(readOnly = true)
    public Event getChatAccess(Long accountId, Long eventId) {
        Account user = getAccount(accountId);
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));
        boolean joined = participantRepository.existsByEventIdAndAccountIdAndStatus(
                eventId, accountId, ParticipantStatus.JOINED
        );
        if (!joined && !canViewEventDashboard(user, event)) {
            throw new ForbiddenException("Chat access is available only to joined participants");
        }
        return event;
    }

    @Transactional
    public Event updateChatAccess(
            Long accountId,
            Long eventId,
            String chatUrl,
            String chatPasscode,
            String chatInstructions
    ) {
        Account user = getAccount(accountId);
        Event event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResourceNotFoundException("Event not found"));
        if (!canEditEvent(user, event)) {
            throw new ForbiddenException("You do not have permission to edit chat access");
        }

        String normalizedUrl = normalizeOptionalText(chatUrl);
        if (normalizedUrl == null) {
            event.updateChatAccess(null, null, null);
        } else {
            validateExternalChatUrl(normalizedUrl);
            event.updateChatAccess(
                    normalizedUrl,
                    normalizeOptionalText(chatPasscode),
                    normalizeOptionalText(chatInstructions)
            );
        }
        return eventRepository.save(event);
    }

    @Transactional(readOnly = true)
    public Long getJoinedCount(Long eventId) {
        return participantRepository.countCapacityOccupyingByEventId(eventId);
    }

    @Transactional(readOnly = true)
    public ParticipantStatus getCurrentUserStatus(Long eventId, Long accountId) {
        if (accountId == null) return null;
        return participantRepository.findByEventIdAndAccountId(eventId, accountId)
                .map(EventParticipant::getStatus)
                .orElse(null);
    }

    // --- Private Lookup Helpers ---

    private Account getAccount(Long accountId) {
        return accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found: " + accountId));
    }

    private boolean meetsEventCrewRequirements(Account user, Event event) {
        if (!event.isKusbfAssociated()) {
            return true;
        }
        return crewMembershipRepository.findByAccountAndStatus(user, CrewMembershipStatus.ACTIVE)
                .map(membership -> membership.getCrew().isKusbfAssociated())
                .orElse(false);
    }

    private boolean normalizeKusbfAssociated(Boolean kusbfAssociated) {
        return kusbfAssociated == null || kusbfAssociated;
    }

    private EventPlanningMode normalizePlanningMode(EventPlanningMode planningMode) {
        return planningMode == null ? EventPlanningMode.MANAGER_PLANNED : planningMode;
    }

    private boolean isBeforeApplicationStart(Event event) {
        return event.getApplicationStartsAt() != null
                && LocalDateTime.now(clock).isBefore(event.getApplicationStartsAt());
    }

    private boolean isAfterPaymentDeadline(Event event) {
        return event.isPaymentRequired()
                && event.getPaymentDeadlineAt() != null
                && !LocalDateTime.now(clock).isBefore(event.getPaymentDeadlineAt());
    }

    private LocalDateTime validateApplicationStartsAt(LocalDateTime applicationStartsAt, LocalDateTime startsAt) {
        if (applicationStartsAt != null && !applicationStartsAt.isBefore(startsAt)) {
            throw new IllegalArgumentException("Application start time must be before event start time");
        }
        return applicationStartsAt;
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
            throw new IllegalArgumentException("Crew member limit must be between 1 and event capacity");
        }
        return crewMemberLimit;
    }

    private void validateCrewCapacity(Account user, Event event) {
        if (isCrewLimitReached(user, event)) {
            throw new IllegalStateException("Crew member limit exceeded");
        }
    }

    private boolean isCrewLimitReached(Account user, Event event) {
        if (event.getCrewMemberLimit() == null) {
            return false;
        }
        CrewMembership membership = crewMembershipRepository
                .findByAccountAndStatus(user, CrewMembershipStatus.ACTIVE)
                .orElse(null);
        if (membership == null) {
            return false;
        }
        long joinedFromCrew = participantRepository.countJoinedByEventIdAndCrewId(
                event.getId(),
                membership.getCrew().getId(),
                ParticipantStatus.JOINED
        );
        return joinedFromCrew >= event.getCrewMemberLimit();
    }

    // --- Command Records ---

    public record CreateEventCommand(
            String title,
            String description,
            String activityType,
            EventPlanningMode planningMode,
            LocalDateTime applicationStartsAt,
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

    public record UpdateEventCommand(
            String title,
            String description,
            String activityType,
            EventPlanningMode planningMode,
            LocalDateTime applicationStartsAt,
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
            EventStatus status
    ) {
        boolean isStatusOnly() {
            return status != null
                    && title == null
                    && description == null
                    && activityType == null
                    && planningMode == null
                    && applicationStartsAt == null
                    && startsAt == null
                    && endsAt == null
                    && locationName == null
                    && locationAddress == null
                    && capacity == null
                    && crewMemberLimit == null
                    && kusbfAssociated == null
                    && visibilityType == null
                    && joinPolicy == null
                    && organizerGroupId == null;
        }
    }
}
