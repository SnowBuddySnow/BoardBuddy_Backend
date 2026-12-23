package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventAllowedCrew
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestApplication
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant
import com.boardbuddy.boardbuddyserver.event.domain.EventPlanningMode
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventAllowedCrewRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventNonMemberParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.annotation.Isolation
import java.net.URI
import java.net.URISyntaxException
import java.time.Clock
import java.time.LocalDateTime

@Service
class EventService(
    private val clock: Clock,
    private val accountRepository: AccountRepository,
    private val crewMembershipRepository: CrewMembershipRepository,
    private val organizerGroupService: OrganizerGroupService,
    private val eventRepository: EventRepository,
    private val participantRepository: EventParticipantRepository,
    private val allowedCrewRepository: EventAllowedCrewRepository,
    private val participantConsentRepository: EventParticipantConsentRepository,
    private val consentService: EventConsentService,
    private val collaboration: EventCrewCollaborationService,
    private val guests: EventGuestApplicationRepository,
    private val verifiedPhones: VerifiedPhoneIdentityRepository,
    private val guestPhoneHash: EventGuestPhoneHash,
    private val nonMemberParticipants: EventNonMemberParticipantRepository? = null,
    private val admission: ApplicationAdmissionService? = null
) {

    // --- Permission Check Helpers ---

    fun canCreateEvent(user: Account, group: EventOrganizerGroup): Boolean {
        return organizerGroupService.canManageParties(user, group.id!!)
    }

    fun canEditEvent(user: Account, event: Event): Boolean {
        if (user.isPlatformAdmin) {
            return true
        }
        return event.legacyOrganizerGroup?.id?.let { organizerGroupService.canManageParties(user, it) }
            ?: collaboration.managesEvent(user, event)
    }

    fun canInviteGuests(user: Account, event: Event): Boolean =
        event.status == EventStatus.OPEN && user.isActive() && canEditEvent(user, event)

    fun canDeleteEvent(user: Account, event: Event): Boolean {
        return canEditEvent(user, event)
    }

    fun canViewEventDashboard(user: Account, event: Event): Boolean {
        if (user.isPlatformAdmin) {
            return true
        }
        return event.legacyOrganizerGroup?.id?.let { organizerGroupService.isMember(user, it) }
            ?: collaboration.managesEvent(user, event)
    }

    fun canViewEvent(user: Account, event: Event): Boolean {
        if (user.isPlatformAdmin) {
            return true
        }
        if (canViewEventDashboard(user, event)) {
            return true
        }
        if (event.status == EventStatus.DRAFT) return false
        if (participantRepository.existsByEventIdAndAccountIdAndStatusIn(
                event.id!!,
                user.id!!,
                listOf(
                    ParticipantStatus.JOINED,
                    ParticipantStatus.PENDING,
                    ParticipantStatus.CONSENT_PENDING,
                    ParticipantStatus.CANCELLED
                )
            )
        ) {
            return true
        }
        if (event.visibilityType == VisibilityType.PUBLIC) {
            return true
        }
        if (event.visibilityType == VisibilityType.LINK_ONLY) {
            return true
        }
        if (event.visibilityType == VisibilityType.CREW_LIMITED) {
            for (crew in eventRepository.findEligibleCrews(event.id!!)) {
                if (crewMembershipRepository.existsByAccountAndCrewAndStatus(
                        user,
                        crew,
                        CrewMembershipStatus.ACTIVE
                    )
                ) {
                    return true
                }
            }
        }
        return false
    }

    fun canJoinEvent(user: Account, event: Event): Boolean {
        if (!hasGroupizeAdmission(user.id!!, event)) return false
        if (!LocalDateTime.now(clock).isBefore(event.startsAt)) return false
        if (event.status != EventStatus.OPEN) {
            return false
        }
        if (isBeforeApplicationStart(event)) {
            return false
        }
        if (isAfterPaymentDeadline(event)) {
            return false
        }
        if (!meetsEventCrewRequirements(user, event)) {
            return false
        }
        if (!canViewEvent(user, event)) {
            return false
        }
        val occupiedCount = occupiedSlots(event)
        if (event.capacityLimited && occupiedCount >= event.capacity) {
            return false
        }
        if (isCrewLimitReached(user, event)) {
            return false
        }
        if (participantRepository.existsByEventIdAndAccountIdAndStatus(
                event.id!!,
                user.id!!,
                ParticipantStatus.REMOVED
            )
        ) {
            return false
        }
        if (event.joinPolicy == JoinPolicy.INVITE_ONLY) {
            return participantRepository.existsByEventIdAndAccountIdAndStatus(
                event.id!!,
                user.id!!,
                ParticipantStatus.PENDING
            )
        }
        return true
    }

    // --- User-Facing APIs ---

    @Transactional(readOnly = true)
    fun listViewableParties(accountId: Long): List<Event> {
        val user = getAccount(accountId)
        return eventRepository.findVisible(accountId, user.isPlatformAdmin, false,
            EventListingService.VISIBLE_STATUSES, org.springframework.data.domain.Pageable.unpaged()).content
    }

    data class MemberEventDetail(val event: Event, val canInviteGuests: Boolean)

    @Transactional(readOnly = true)
    fun getEventDetail(accountId: Long, eventId: Long): MemberEventDetail {
        val user = getAccount(accountId)
        val event = viewableEvent(user, eventId)
        return MemberEventDetail(event, canInviteGuests(user, event))
    }

    @Transactional(readOnly = true)
    fun getEvent(accountId: Long, eventId: Long): Event = viewableEvent(getAccount(accountId), eventId)

    private fun viewableEvent(user: Account, eventId: Long): Event {
        val event = eventRepository.findById(eventId)
            .orElseThrow { ResourceNotFoundException("Event not found") }
        if (!canViewEvent(user, event)) {
            throw ResourceNotFoundException("Event not found")
        }
        return event
    }

    @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    fun admissionStatus(accountId: Long, eventId: Long, action: ApplicationAdmissionService.Action): ApplicationAdmissionService.View {
        val user = getAccount(accountId)
        val event = getEvent(accountId, eventId)
        if (action != ApplicationAdmissionService.Action.LEAVE) {
            if (!user.isActive() || !hasGroupizeAdmission(accountId, event) || !meetsEventCrewRequirements(user, event)) {
                throw ForbiddenException("You are not eligible to apply for this event")
            }
            check(event.status == EventStatus.OPEN &&
                !isAfterPaymentDeadline(event) && LocalDateTime.now(clock).isBefore(event.startsAt)) { "Event applications are not open" }
            if (participantRepository.existsByEventIdAndAccountIdAndStatus(eventId, accountId, ParticipantStatus.REMOVED)) {
                throw ForbiddenException("You have been removed from this event")
            }
            if (event.joinPolicy == JoinPolicy.INVITE_ONLY && !participantRepository.existsByEventIdAndAccountIdAndStatus(
                    eventId, accountId, ParticipantStatus.PENDING)) throw ForbiddenException("Invite required")
        }
        // Before opening, applicants wait in the room and are shuffled at the opening instant.
        val opensAt = event.applicationStartsAt?.takeIf { isBeforeApplicationStart(event) }
            ?.atZone(clock.zone)?.toInstant()?.toEpochMilli()
        return checkNotNull(admission).update(ApplicationAdmissionService.eventScope(eventId),
            ApplicationAdmissionService.accountPrincipal(accountId), action, opensAt)
    }

    // Counts and retries must observe commits made by the previous event-lock holder, not the
    // REPEATABLE_READ snapshot that the initial account lookup can establish before waiting.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun joinEvent(accountId: Long, eventId: Long, admissionTicket: String? = null): EventParticipant {
        val user = getAccount(accountId)
        if (!user.isActive()) {
            throw ForbiddenException("Complete your profile before joining an event")
        }
        val event = lockForMutation(eventId)

        if (!canViewEvent(user, event)) {
            throw ResourceNotFoundException("Event not found")
        }
        if (!hasGroupizeAdmission(user.id!!, event)) {
            throw ForbiddenException("Join the parent event and wait for a subevent assignment")
        }

        if (!meetsEventCrewRequirements(user, event)) {
            throw ForbiddenException("KUSBF event requires membership in an active KUSBF-associated crew")
        }

        if (event.status != EventStatus.OPEN) {
            throw IllegalStateException("Closed event cannot be joined")
        }

        if (isBeforeApplicationStart(event)) {
            throw IllegalStateException("Event applications have not opened yet")
        }
        if (isAfterPaymentDeadline(event)) {
            throw IllegalStateException("The payment deadline for this event has passed")
        }

        val existing = participantRepository.findByEventIdAndAccountId(event.id!!, user.id!!)
            .orElse(null)
        if (participantRepository.existsByEventIdAndAccountIdAndStatus(
                event.id!!,
                user.id!!,
                ParticipantStatus.REMOVED
            )
        ) {
            throw ForbiddenException("You have been removed from this event")
        }

        // A retry reads the existing application; it must not compete with its
        // own capacity/crew slot, restart consent, or require a second invitation.
        // PENDING is still an actionable invitation for INVITE_ONLY events.
        if (existing != null && (
                existing.status == ParticipantStatus.JOINED ||
                existing.status == ParticipantStatus.CONSENT_PENDING ||
                (existing.status == ParticipantStatus.PENDING && event.joinPolicy != JoinPolicy.INVITE_ONLY)
            )
        ) {
            return existing
        }

        // Existing applications above remain idempotently readable; no new admissions at/after start.
        if (!LocalDateTime.now(clock).isBefore(event.startsAt)) {
            throw IllegalStateException("Event applications have closed because the event has started")
        }

        admission?.requireTicket(ApplicationAdmissionService.eventScope(event.id!!), ApplicationAdmissionService.accountPrincipal(accountId), admissionTicket)
        requireNoGuestApplication(user.id!!, event.id!!)
        val occupiedCount = occupiedSlots(event)
        if (event.capacityLimited && occupiedCount >= event.capacity) {
            throw IllegalStateException("Event capacity exceeded")
        }

        val targetStatus = if (event.joinPolicy == JoinPolicy.APPROVAL_REQUIRED) {
            ParticipantStatus.PENDING
        } else {
            ParticipantStatus.JOINED
        }

        if (targetStatus == ParticipantStatus.JOINED) {
            validateCrewCapacity(user, event)
        }

        if (event.joinPolicy == JoinPolicy.INVITE_ONLY) {
            val invite = participantRepository.findByEventIdAndAccountIdAndStatus(
                event.id!!,
                user.id!!,
                ParticipantStatus.PENDING
            ).orElseThrow { ForbiddenException("Invite required to join this event") }
            if (!consentService.prepareForConsent(event, invite, ParticipantStatus.JOINED)) {
                invite.status = ParticipantStatus.JOINED
                invite.initializePaymentStatus(event.isPaymentRequired())
            }
            return participantRepository.save(invite)
        }

        if (existing != null) {
            existing.status = targetStatus
            existing.cancelledAt = null
            existing.cancellationReason = null
            val awaitingConsent = consentService.prepareForConsent(event, existing, targetStatus)
            if (!awaitingConsent && targetStatus == ParticipantStatus.JOINED) {
                existing.initializePaymentStatus(event.isPaymentRequired())
            }
            return participantRepository.save(existing)
        }

        val participant = EventParticipant(
            event = event,
            account = user,
            status = targetStatus,
            joinedAt = LocalDateTime.now(clock)
        )

        val awaitingConsent = consentService.prepareForConsent(event, participant, targetStatus)
        if (!awaitingConsent && targetStatus == ParticipantStatus.JOINED) {
            participant.initializePaymentStatus(event.isPaymentRequired())
        }
        return participantRepository.save(participant)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun cancelParticipation(accountId: Long, eventId: Long): EventParticipant {
        val user = getAccount(accountId)
        val event = lockForMutation(eventId)

        if (!canViewEvent(user, event)) {
            throw ResourceNotFoundException("Event not found")
        }

        // Serialize with final consent submission so a stale cancellation cannot erase completion metadata.
        val participant = participantRepository.findByEventIdAndAccountIdForUpdate(event.id!!, user.id!!)
            .orElseThrow { IllegalArgumentException("Not a participant of this event") }

        if (participant.status == ParticipantStatus.REMOVED) {
            throw ForbiddenException("You cannot cancel membership if you were removed")
        }

        if (event.groupizeEnabled) {
            cancelSubeventParticipations(eventId, accountId, ParticipantStatus.CANCELLED)
        }
        participant.cancel()
        consentService.discardDrafts(participant.id)
        return participantRepository.save(participant)
    }

    // --- Dashboard / Organizer APIs ---

    @Transactional(readOnly = true)
    fun listDashboardParties(accountId: Long): List<Event> {
        val user = getAccount(accountId)
        return eventRepository.findVisible(accountId, user.isPlatformAdmin, true,
            EventListingService.VISIBLE_STATUSES, org.springframework.data.domain.Pageable.unpaged()).content
    }

    @Transactional
    fun createEvent(accountId: Long, command: CreateEventCommand): Event {
        val user = getAccount(accountId)
        require((command.organizerGroupId == null) != (command.hostCrewId == null)) {
            "Specify either a host crew or an organizer group"
        }
        val group = command.organizerGroupId?.let { organizerGroupService.requireGroup(it) }
        if (group != null && !canCreateEvent(user, group)) {
            throw ForbiddenException("You do not have permission to create parties for this group")
        }
        val host = command.hostCrewId?.let { collaboration.requireHostCrew(user, it) }
            ?: group?.let { organizerGroupService.getCrewSnapshot(it.id!!).singleOrNull()?.crew }

        val event = Event(
            title = command.title,
            description = command.description,
            activityType = command.activityType,
            planningMode = normalizePlanningMode(command.planningMode),
            applicationStartsAt = validateApplicationStartsAt(command.applicationStartsAt, command.startsAt),
            startsAt = command.startsAt,
            endsAt = command.endsAt,
            locationName = command.locationName,
            locationAddress = command.locationAddress,
            capacity = command.capacity,
            crewMemberLimit = validateCrewMemberLimit(command.crewMemberLimit, command.capacity, command.visibilityType, command.capacityLimited ?: true),
            kusbfAssociated = normalizeKusbfAssociated(command.kusbfAssociated),
            status = EventStatus.DRAFT,
            visibilityType = command.visibilityType,
            joinPolicy = command.joinPolicy,
            createdByUserId = user.id!!,
            organizerGroup = group ?: organizerGroupService.crewHostReference(),
            hostCrew = host,
            showOnSeasonCalendar = command.showOnSeasonCalendar ?: false,
            capacityLimited = command.capacityLimited ?: true,
            allowNonMemberApplications = command.allowNonMemberApplications ?: false
        )

        val saved = eventRepository.save(event)
        saveAllowedCrews(saved)
        if (command.invitedCrewId != null && saved.hostCrew != null) {
            collaboration.invite(accountId, saved.id!!, command.invitedCrewId)
        }
        return saved
    }

    private fun saveAllowedCrews(event: Event) {
        if (event.visibilityType != VisibilityType.CREW_LIMITED) return

        val organizer = event.legacyOrganizerGroup
        val hosts = organizer?.let { organizerGroupService.getCrewSnapshot(it.id!!).map { snapshot -> snapshot.crew } }
            ?: listOf(checkNotNull(event.resolvedHostCrew))
        check(hosts.isNotEmpty()) { "Crew-limited parties require at least one organizer crew" }
        require(!event.isKusbfAssociated() || hosts.all { it.isKusbfAssociated() }) {
            "KUSBF parties can only allow KUSBF crews"
        }
        if (organizer != null) {
            hosts.forEach { allowedCrewRepository.save(EventAllowedCrew(event = event, crew = it)) }
        }
    }

    @Transactional(readOnly = true)
    fun getEventDashboard(accountId: Long, eventId: Long): Event {
        val user = getAccount(accountId)
        val event = eventRepository.findById(eventId)
            .orElseThrow { ResourceNotFoundException("Event not found") }

        if (!canViewEventDashboard(user, event)) {
            throw ForbiddenException("You do not have permission to view this event dashboard")
        }

        return event
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateEvent(accountId: Long, eventId: Long, command: UpdateEventCommand): Event {
        val user = getAccount(accountId)
        val event = lockForMutation(eventId)

        if (!canEditEvent(user, event)) {
            throw ForbiddenException("You do not have permission to edit this event")
        }

        if (command.isStatusOnly()) {
            event.status = command.status!!
            return eventRepository.save(event)
        }
        if (command.isNonMemberToggleOnly()) {
            event.allowNonMemberApplications = command.allowNonMemberApplications!!
            return eventRepository.save(event)
        }
        if (command.title.isNullOrBlank() ||
            command.startsAt == null ||
            command.capacity == null ||
            command.visibilityType == null ||
            command.joinPolicy == null
        ) {
            throw IllegalArgumentException(
                "Title, start time, capacity, visibility type, and join policy are required when editing an event"
            )
        }

        require(event.legacyOrganizerGroup != null || command.organizerGroupId == null) {
            "Crew-hosted events cannot be transferred to an organizer group"
        }
        if (command.organizerGroupId != null && command.organizerGroupId != event.organizerGroup.id &&
            (event.parentEvent != null || eventRepository.existsByParentEventId(eventId))) {
            throw IllegalStateException("Grouped events must retain their organizer group")
        }
        if (guests.existsByEventIdAndStatusIn(eventId, EventGuestApplication.ACTIVE_STATUSES)) {
            require(command.visibilityType in setOf(VisibilityType.PUBLIC, VisibilityType.LINK_ONLY) &&
                command.joinPolicy != JoinPolicy.INVITE_ONLY && !normalizeKusbfAssociated(command.kusbfAssociated) &&
                command.crewMemberLimit == null) {
                "Event settings must remain compatible with existing guest applications"
            }
        }
        val limited = command.capacityLimited ?: event.capacityLimited
        val occupied = occupiedSlots(event)
        require(!limited || command.capacity >= occupied) { "Capacity is below the current participant count" }
        event.capacityLimited = limited
        command.showOnSeasonCalendar?.let { event.showOnSeasonCalendar = it }
        command.allowNonMemberApplications?.let { event.allowNonMemberApplications = it }
        var group = event.organizerGroup
        if (command.organizerGroupId != null && command.organizerGroupId != group.id) {
            group = organizerGroupService.requireGroup(command.organizerGroupId)
            if (!canCreateEvent(user, group)) {
                throw ForbiddenException("You do not have permission to transfer event to this group")
            }
        }

        event.update(
            command.title,
            command.description,
            command.activityType,
            if (command.planningMode == null) event.planningMode else command.planningMode,
            validateApplicationStartsAt(command.applicationStartsAt, command.startsAt),
            command.startsAt,
            command.endsAt,
            command.locationName,
            command.locationAddress,
            command.capacity,
            validateCrewMemberLimit(command.crewMemberLimit, command.capacity, command.visibilityType, event.capacityLimited),
            normalizeKusbfAssociated(command.kusbfAssociated),
            command.visibilityType,
            command.joinPolicy,
            group
        )

        if (command.status != null) {
            event.status = command.status
        }

        val saved = eventRepository.save(event)

        // Update allowed crews
        allowedCrewRepository.deleteByEventId(event.id!!)
        saveAllowedCrews(saved)

        return saved
    }

    @Transactional
    fun deleteEvent(accountId: Long, eventId: Long) {
        val user = getAccount(accountId)
        val event = eventRepository.findById(eventId)
            .orElseThrow { ResourceNotFoundException("Event not found") }

        if (!canDeleteEvent(user, event)) {
            throw ForbiddenException("You do not have permission to delete this event")
        }
        if (event.parentEvent != null || eventRepository.existsByParentEventId(eventId)) {
            throw IllegalStateException("Grouped events must be closed or cancelled instead of deleted")
        }
        if (participantConsentRepository.existsByConsentItemEventId(eventId) ||
            guests.existsByEventId(eventId) ||
            (nonMemberParticipants?.existsByEventId(eventId) == true)
        ) {
            throw IllegalStateException(
                "Events with consent evidence cannot be deleted; close or archive the event instead"
            )
        }

        eventRepository.delete(event)
    }

    @Transactional(readOnly = true)
    fun listParticipants(accountId: Long, eventId: Long): List<EventParticipant> {
        val user = getAccount(accountId)
        val event = eventRepository.findById(eventId)
            .orElseThrow { ResourceNotFoundException("Event not found") }

        if (!canViewEventDashboard(user, event)) {
            throw ForbiddenException("You do not have permission to view participants")
        }

        return participantRepository.findByEventId(eventId)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateParticipantStatus(accountId: Long, eventId: Long, targetUserId: Long, newStatus: ParticipantStatus): EventParticipant {
        val user = getAccount(accountId)
        val event = lockForMutation(eventId)

        if (!canEditEvent(user, event)) {
            throw ForbiddenException("You do not have permission to manage participants")
        }

        val participant = participantRepository.findByEventIdAndAccountIdForUpdate(eventId, targetUserId)
            .orElseThrow { ResourceNotFoundException("Participant not found") }

        if (newStatus == ParticipantStatus.JOINED && !hasGroupizeAdmission(participant.account.id!!, event)) {
            throw ForbiddenException("A current parent application and subevent assignment are required")
        }

        if (newStatus == ParticipantStatus.JOINED &&
            participant.consentCompletedAt == null &&
            consentService.hasConsentItems(eventId)
        ) {
            throw IllegalStateException("Participant must complete required event consents before joining")
        }

        if (event.groupizeEnabled && event.capacityLimited &&
            newStatus in GroupizeService.ACTIVE_POOL && participant.status !in GroupizeService.ACTIVE_POOL
        ) {
            val activeCount = participantRepository.countByEventIdAndStatusIn(eventId, GroupizeService.ACTIVE_POOL)
            if (activeCount >= event.capacity) {
                throw IllegalStateException("Event capacity exceeded")
            }
        }

        if (newStatus == ParticipantStatus.JOINED && participant.status != ParticipantStatus.JOINED) {
            requireNoGuestApplication(participant.account.id!!, eventId)
            if (!event.groupizeEnabled && event.capacityLimited && occupiedSlots(event) >= event.capacity) {
                throw IllegalStateException("Event capacity exceeded")
            }
            validateCrewCapacity(participant.account, event)
        }

        participant.status = newStatus
        if (event.groupizeEnabled && newStatus in listOf(ParticipantStatus.CANCELLED, ParticipantStatus.REMOVED)) {
            cancelSubeventParticipations(eventId, targetUserId, newStatus)
        }
        if (newStatus == ParticipantStatus.JOINED) {
            participant.initializePaymentStatus(event.isPaymentRequired())
        }
        if (newStatus == ParticipantStatus.CANCELLED) {
            participant.cancelledAt = LocalDateTime.now(clock)
        } else {
            participant.cancelledAt = null
        }

        return participantRepository.save(participant)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateParticipantManagementDetails(
        accountId: Long,
        eventId: Long,
        targetUserId: Long,
        paymentStatus: PaymentStatus?,
        managerMemo: String?
    ): EventParticipant {
        val user = getAccount(accountId)
        val event = lockForMutation(eventId)

        if (!canEditEvent(user, event)) {
            throw ForbiddenException("You do not have permission to manage participants")
        }

        val participant = participantRepository.findByEventIdAndAccountIdForUpdate(eventId, targetUserId)
            .orElseThrow { ResourceNotFoundException("Participant not found") }
        val paymentChanged = participant.paymentStatus != paymentStatus
        // An explicit child payment correction becomes independent; memo-only edits retain its credit source.
        if (paymentChanged) participant.paymentCreditParticipant = null
        participant.updateManagementDetails(paymentStatus, managerMemo)
        if (paymentChanged) {
            participantRepository.findByPaymentCreditSourceForUpdate(participant.id!!).forEach { child ->
                child.paymentStatus = if (!child.event.isPaymentRequired()) null
                    else if (paymentStatus == PaymentStatus.PAID) PaymentStatus.PAID else PaymentStatus.UNPAID
            }
        }
        return participantRepository.save(participant)
    }

    @Transactional(readOnly = true)
    fun getChatAccess(accountId: Long, eventId: Long): Event {
        val user = getAccount(accountId)
        val event = eventRepository.findById(eventId)
            .orElseThrow { ResourceNotFoundException("Event not found") }
        val joined = participantRepository.existsByEventIdAndAccountIdAndStatus(
            eventId, accountId, ParticipantStatus.JOINED
        )
        if (!joined && !canViewEventDashboard(user, event)) {
            throw ForbiddenException("Chat access is available only to joined participants")
        }
        return event
    }

    @Transactional
    fun updateChatAccess(
        accountId: Long,
        eventId: Long,
        chatUrl: String?,
        chatPasscode: String?,
        chatInstructions: String?
    ): Event {
        val user = getAccount(accountId)
        val event = lockForMutation(eventId)
        if (!canEditEvent(user, event)) {
            throw ForbiddenException("You do not have permission to edit chat access")
        }

        val normalizedUrl = normalizeOptionalText(chatUrl)
        if (normalizedUrl == null) {
            event.updateChatAccess(null, null, null)
        } else {
            validateExternalChatUrl(normalizedUrl)
            event.updateChatAccess(
                normalizedUrl,
                normalizeOptionalText(chatPasscode),
                normalizeOptionalText(chatInstructions)
            )
        }
        return eventRepository.save(event)
    }

    @Transactional(readOnly = true)
    fun getJoinedCount(eventId: Long): Long {
        val event = eventRepository.findById(eventId).orElse(null) ?: return 0
        return occupiedSlots(event)
    }

    private fun occupiedSlots(event: Event): Long {
        val eventId = event.id!!
        if (event.groupizeEnabled) {
            return participantRepository.countByEventIdAndStatusIn(eventId, GroupizeService.ACTIVE_POOL)
        }
        return participantRepository.countCapacityOccupyingByEventId(eventId) +
            guests.countByEventIdAndStatus(eventId, ParticipantStatus.JOINED) +
            (nonMemberParticipants?.countByEventIdAndStatusAndConvertedParticipantIsNull(eventId, ParticipantStatus.JOINED) ?: 0L)
    }

    private fun requireNoGuestApplication(accountId: Long, eventId: Long) {
        val identity = verifiedPhones.findByAccountId(accountId).orElse(null) ?: return
        if (nonMemberParticipants?.existsByEventIdAndNonMemberNormalizedPhoneNumberAndStatusInAndConvertedParticipantIsNull(
                eventId,
                identity.normalizedPhoneNumber,
                listOf(ParticipantStatus.JOINED, ParticipantStatus.PENDING, ParticipantStatus.REMOVED)
            ) == true
        ) {
            throw IllegalStateException("A non-member application already exists for this verified phone number")
        }
        val guest = guests.findByEventIdAndPhoneFingerprint(eventId, guestPhoneHash.lookup(identity.normalizedPhoneNumber)) ?: return
        check(guests.currentStatus(eventId, guest.applicationNumber) == ParticipantStatus.CANCELLED) {
            "A guest application already exists for this verified phone number"
        }
    }

    @Transactional(readOnly = true)
    fun getCurrentUserStatus(eventId: Long, accountId: Long?): ParticipantStatus? {
        if (accountId == null) return null
        return participantRepository.findByEventIdAndAccountId(eventId, accountId)
            .map { it.status }
            .orElse(null)
    }

    /** Assignment eligibility only; ordinary event admission checks still apply. Null for root events. */
    @Transactional(readOnly = true)
    fun getGroupizeAdmissionAllowed(event: Event, accountId: Long): Boolean? {
        if (event.parentEvent == null) return null
        return hasGroupizeAdmission(accountId, event)
    }

    // --- Private Lookup Helpers ---

    private fun getAccount(accountId: Long): Account {
        return accountRepository.findById(accountId)
            .orElseThrow { IllegalArgumentException("Account not found: $accountId") }
    }

    private fun meetsEventCrewRequirements(user: Account, event: Event): Boolean {
        if (!event.isKusbfAssociated()) {
            return true
        }
        return crewMembershipRepository.findByAccountAndStatus(user, CrewMembershipStatus.ACTIVE)
            .map { it.crew.isKusbfAssociated() }
            .orElse(false)
    }

    private fun normalizeKusbfAssociated(kusbfAssociated: Boolean?): Boolean {
        return kusbfAssociated == null || kusbfAssociated
    }

    private fun normalizePlanningMode(planningMode: EventPlanningMode?): EventPlanningMode {
        return planningMode ?: EventPlanningMode.MANAGER_PLANNED
    }

    private fun isBeforeApplicationStart(event: Event): Boolean {
        return event.applicationStartsAt != null &&
            LocalDateTime.now(clock).isBefore(event.applicationStartsAt)
    }

    private fun lockForMutation(eventId: Long): Event {
        eventRepository.findParentId(eventId).orElse(null)?.let {
            eventRepository.findByIdForUpdate(it).orElseThrow { ResourceNotFoundException("Parent event not found") }
        }
        return eventRepository.findByIdForUpdate(eventId).orElseThrow { ResourceNotFoundException("Event not found") }
    }

    private fun cancelSubeventParticipations(eventId: Long, accountId: Long, status: ParticipantStatus) {
        // Consent completion locks the participant independently of the event lock.
        participantRepository.findSubeventParticipationsForUpdate(eventId, accountId).forEach { child ->
            if (child.status in GroupizeService.ACTIVE_POOL) {
                child.cancel()
                child.status = status
                child.cancellationReason = "PARENT_APPLICATION_CANCELLED"
                consentService.discardDrafts(child.id)
            }
        }
    }

    private fun hasGroupizeAdmission(accountId: Long, event: Event): Boolean {
        val parent = event.parentEvent ?: return true
        return participantRepository.hasGroupizeAssignment(event.id!!, accountId) &&
            participantRepository.existsByEventIdAndAccountIdAndStatusIn(parent.id!!, accountId,
                listOf(ParticipantStatus.JOINED, ParticipantStatus.PENDING))
    }

    private fun isAfterPaymentDeadline(event: Event): Boolean {
        return event.isPaymentRequired() &&
            event.paymentDeadlineAt != null &&
            !LocalDateTime.now(clock).isBefore(event.paymentDeadlineAt)
    }

    private fun validateApplicationStartsAt(applicationStartsAt: LocalDateTime?, startsAt: LocalDateTime): LocalDateTime? {
        if (applicationStartsAt != null && !applicationStartsAt.isBefore(startsAt)) {
            throw IllegalArgumentException("Application start time must be before event start time")
        }
        return applicationStartsAt
    }

    private fun normalizeOptionalText(value: String?): String? {
        if (value.isNullOrBlank()) {
            return null
        }
        return value.trim()
    }

    private fun validateExternalChatUrl(chatUrl: String) {
        try {
            val uri = URI(chatUrl)
            if (!"https".equals(uri.scheme, ignoreCase = true) || uri.host == null || uri.userInfo != null) {
                throw IllegalArgumentException("Chat URL must be a valid HTTPS URL")
            }
        } catch (exception: URISyntaxException) {
            throw IllegalArgumentException("Chat URL must be a valid HTTPS URL")
        }
    }

    private fun validateCrewMemberLimit(crewMemberLimit: Int?, capacity: Int, visibilityType: VisibilityType, capacityLimited: Boolean = true): Int? {
        if (crewMemberLimit == null) {
            return null
        }
        if (visibilityType != VisibilityType.PUBLIC && visibilityType != VisibilityType.CREW_LIMITED) {
            throw IllegalArgumentException("Crew member limit is only available for public or crew-limited parties")
        }
        if (crewMemberLimit < 1 || (capacityLimited && crewMemberLimit > capacity)) {
            throw IllegalArgumentException("Crew member limit must be between 1 and event capacity")
        }
        return crewMemberLimit
    }

    private fun validateCrewCapacity(user: Account, event: Event) {
        if (isCrewLimitReached(user, event)) {
            throw IllegalStateException("Crew member limit exceeded")
        }
    }

    private fun isCrewLimitReached(user: Account, event: Event): Boolean {
        if (event.crewMemberLimit == null) {
            return false
        }
        val membership = crewMembershipRepository
            .findByAccountAndStatus(user, CrewMembershipStatus.ACTIVE)
            .orElse(null) ?: return false
        val joinedFromCrew = participantRepository.countJoinedByEventIdAndCrewId(
            event.id!!,
            membership.crew.id!!,
            ParticipantStatus.JOINED
        )
        return joinedFromCrew >= event.crewMemberLimit!!
    }

    data class CreateEventCommand(
        val title: String,
        val description: String?,
        val activityType: String?,
        val planningMode: EventPlanningMode?,
        val applicationStartsAt: LocalDateTime?,
        val startsAt: LocalDateTime,
        val endsAt: LocalDateTime?,
        val locationName: String?,
        val locationAddress: String?,
        val capacity: Int,
        val crewMemberLimit: Int?,
        val kusbfAssociated: Boolean?,
        val visibilityType: VisibilityType,
        val joinPolicy: JoinPolicy,
        val organizerGroupId: Long?,
        val capacityLimited: Boolean? = null,
        val showOnSeasonCalendar: Boolean? = null,
        val hostCrewId: Long? = null,
        val allowNonMemberApplications: Boolean? = null,
        val invitedCrewId: Long? = null
    )

    data class UpdateEventCommand(
        val title: String?,
        val description: String?,
        val activityType: String?,
        val planningMode: EventPlanningMode?,
        val applicationStartsAt: LocalDateTime?,
        val startsAt: LocalDateTime?,
        val endsAt: LocalDateTime?,
        val locationName: String?,
        val locationAddress: String?,
        val capacity: Int?,
        val crewMemberLimit: Int?,
        val kusbfAssociated: Boolean?,
        val visibilityType: VisibilityType?,
        val joinPolicy: JoinPolicy?,
        val organizerGroupId: Long?,
        val status: EventStatus?,
        val capacityLimited: Boolean? = null,
        val showOnSeasonCalendar: Boolean? = null,
        val allowNonMemberApplications: Boolean? = null
    ) {
        fun isStatusOnly(): Boolean {
            return status != null &&
                title == null &&
                description == null &&
                activityType == null &&
                planningMode == null &&
                applicationStartsAt == null &&
                startsAt == null &&
                endsAt == null &&
                locationName == null &&
                locationAddress == null &&
                capacity == null &&
                crewMemberLimit == null &&
                kusbfAssociated == null &&
                visibilityType == null &&
                joinPolicy == null &&
                organizerGroupId == null && capacityLimited == null && showOnSeasonCalendar == null &&
                allowNonMemberApplications == null
        }

        fun isNonMemberToggleOnly(): Boolean {
            return allowNonMemberApplications != null &&
                status == null &&
                title == null &&
                description == null &&
                activityType == null &&
                planningMode == null &&
                applicationStartsAt == null &&
                startsAt == null &&
                endsAt == null &&
                locationName == null &&
                locationAddress == null &&
                capacity == null &&
                crewMemberLimit == null &&
                kusbfAssociated == null &&
                visibilityType == null &&
                joinPolicy == null &&
                organizerGroupId == null && capacityLimited == null && showOnSeasonCalendar == null
        }
    }
}
