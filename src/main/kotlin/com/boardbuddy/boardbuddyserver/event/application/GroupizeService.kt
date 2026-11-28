package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.*
import com.boardbuddy.boardbuddyserver.event.infrastructure.*
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import jakarta.persistence.EntityManager
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDateTime
import kotlin.random.Random

@Service
class GroupizeService(
    private val events: EventRepository,
    private val participants: EventParticipantRepository,
    private val guests: EventGuestApplicationRepository,
    private val assignments: EventGroupAssignmentRepository,
    private val accounts: AccountRepository,
    private val profiles: AccountProfileRepository,
    private val memberships: CrewMembershipRepository,
    private val consents: EventConsentItemRepository,
    private val contacts: EventContactRepository,
    private val allowedCrews: EventAllowedCrewRepository,
    private val eventService: EventService,
    private val consentService: EventConsentService,
    private val clock: Clock,
    private val entityManager: EntityManager
) {
    @Transactional(readOnly = true)
    fun state(actorId: Long, parentId: Long): State = view(snapshot(managed(actorId, parentId)))

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun configure(actorId: Long, parentId: Long, maximum: Int?, token: String? = null): State {
        val parent = managed(actorId, parentId, true)
        if (token != null) requireCurrent(lockedSnapshot(parent), token)
        require(maximum == null || maximum > 0) { "Applicant maximum must be positive or unlimited" }
        check(!guests.existsByEventIdAndStatusIn(parentId, EventGuestApplication.ACTIVE_STATUSES)) {
            "Groupize cannot be enabled while guest applications are active"
        }
        val active = participants.countByEventIdAndStatusIn(parentId, ACTIVE_POOL)
        require(maximum == null || maximum >= active) { "Applicant maximum is below the current applicant count" }
        parent.groupizeEnabled = true
        parent.capacityLimited = maximum != null
        if (maximum != null) parent.capacity = maximum
        parent.groupizeRevision++
        return persistedState(parent)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun createChildren(actorId: Long, parentId: Long, revisionToken: String, commands: List<ChildCommand>): State {
        val parent = managed(actorId, parentId, true)
        val before = lockedSnapshot(parent)
        requireCurrent(before, revisionToken)
        require(parent.groupizeEnabled) { "Enable Groupize before creating subevents" }
        require(commands.isNotEmpty() && commands.size <= 50 && before.children.size + commands.size <= 50) {
            "Groupize supports between 1 and 50 subevents"
        }
        val actor = accounts.findById(actorId).orElseThrow { ResourceNotFoundException("Account not found") }
        commands.forEach { command ->
            val title = command.title?.trim()?.takeIf { it.isNotEmpty() } ?: parent.title
            require(title.length <= 100) { "Subevent title exceeds 100 characters" }
            require(command.capacity == null || command.capacity > 0) { "Subevent capacity must be positive" }
            val child = events.save(Event(
                title = title, description = parent.description, activityType = parent.activityType,
                planningMode = parent.planningMode, applicationStartsAt = parent.applicationStartsAt,
                startsAt = parent.startsAt, endsAt = parent.endsAt, locationName = parent.locationName,
                locationAddress = parent.locationAddress, chatUrl = parent.chatUrl, chatPasscode = parent.chatPasscode,
                chatInstructions = parent.chatInstructions, capacity = command.capacity ?: parent.capacity,
                capacityLimited = command.capacityLimited ?: if (command.capacity != null) true else parent.capacityLimited,
                crewMemberLimit = parent.crewMemberLimit, consentWindowMinutes = parent.consentWindowMinutes,
                paymentRequired = parent.paymentRequired, participationFee = parent.participationFee,
                paymentCurrency = parent.paymentCurrency, bankName = parent.bankName,
                bankAccountNumber = parent.bankAccountNumber, bankAccountHolder = parent.bankAccountHolder,
                paymentDeadlineAt = parent.paymentDeadlineAt, paymentInstructions = parent.paymentInstructions,
                refundPolicy = parent.refundPolicy, kusbfAssociated = parent.kusbfAssociated,
                status = if (parent.status == EventStatus.CLOSED) EventStatus.DRAFT else parent.status,
                visibilityType = parent.visibilityType, joinPolicy = parent.joinPolicy,
                createdByUserId = actorId, organizerGroup = parent.organizerGroup, parentEvent = parent
            ))
            contacts.findByEvent(parent).ifPresent { contact ->
                contacts.save(EventContact(event = child, type = contact.type, value = contact.value, note = contact.note))
            }
            allowedCrews.findByEventId(parentId).forEach {
                allowedCrews.save(EventAllowedCrew(event = child, crew = it.crew))
            }
            consents.findByEventIdOrderByDisplayOrderAscIdAsc(parentId).forEach {
                consents.save(EventConsentItem(event = child, category = it.category, title = it.title,
                    content = it.content, contentHash = it.contentHash, responseType = it.responseType,
                    required = it.required, displayOrder = it.displayOrder, documentVersion = 1, createdBy = actor))
            }
        }
        parent.groupizeRevision++
        return persistedState(parent)
    }

    @Transactional(readOnly = true)
    fun preview(actorId: Long, parentId: Long, token: String, placements: List<Placement>, randomize: Boolean,
                seed: Long?): Plan {
        val current = snapshot(managed(actorId, parentId))
        requireCurrent(current, token)
        var plan = placements
        if (randomize) {
            val fixed = placements.filter { it.locked }
            validate(current, fixed)
            val fixedUsers = fixed.map { it.userId }.toSet()
            val removed = current.childParticipants.filter { it.status == ParticipantStatus.REMOVED }
                .groupBy { it.account.id }.mapValues { (_, members) -> members.map { it.event.id }.toSet() }
            val assigned = current.assignments.groupBy { it.childEvent.id }.mapValues { (_, members) -> members.map { it.account.id }.toSet() }
            val external = current.childParticipants.filter { it.status in ACTIVE_POOL && it.account.id !in assigned[it.event.id].orEmpty() }
                .groupBy { it.event.id }.mapValues { (_, members) -> members.map { it.account.id!! }.toSet() }
            plan = GroupizeAllocator.allocate(
                current.pool.filter { eligible(it) && it.account.id !in fixedUsers }.map { applicant ->
                    GroupizeAllocator.Applicant(applicant.account.id!!, current.crewIds[applicant.account.id],
                        current.children.filter { allocationRestriction(current, applicant.account.id!!, it) == null &&
                            it.id !in removed[applicant.account.id].orEmpty() }.map { it.id!! })
                },
                current.children.map { GroupizeAllocator.Child(it.id!!, if (it.capacityLimited) it.capacity else null,
                    it.crewMemberLimit, external[it.id].orEmpty()) }, fixed, current.crewIds,
                Random(seed ?: SecureRandom().nextLong())
            )
        }
        validate(current, plan)
        return Plan(token, plan, current.pool.filter { eligible(it) && plan.none { placement -> placement.userId == it.account.id } }
            .map { it.account.id!! })
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun apply(actorId: Long, parentId: Long, token: String, placements: List<Placement>): State {
        val parent = managed(actorId, parentId, true)
        val current = lockedSnapshot(parent)
        if (token != fingerprint(current) && placements.sortedBy { it.userId } ==
            current.assignments.map { Placement(it.account.id!!, it.childEvent.id!!, it.placementLocked) }.sortedBy { it.userId }) {
            return view(current)
        }
        requireCurrent(current, token)
        validate(current, placements)
        val target = placements.associateBy { it.userId }
        val existing = current.assignments.associateBy { it.account.id!! }
        // Validate financial reconciliation before changing any participant or placement.
        current.assignments.filter { target[it.account.id]?.childEventId != it.childEvent.id }.forEach { old ->
            current.childParticipants.firstOrNull { it.event.id == old.childEvent.id && it.account.id == old.account.id }?.let {
                require(it.paymentStatus != PaymentStatus.PAID || it.paymentCreditParticipant != null) {
                    "A paid subevent participation must be reconciled before reassignment or removal"
                }
            }
        }
        placements.filter { existing[it.userId]?.childEvent?.id != it.childEventId }.forEach { placement ->
            val applicant = current.pool.single { it.account.id == placement.userId }
            val child = current.children.single { it.id == placement.childEventId }
            if (applicant.paymentStatus == PaymentStatus.PAID && child.paymentRequired) {
                require(parent.paymentRequired && parent.participationFee?.compareTo(child.participationFee) == 0 &&
                    parent.paymentCurrency == child.paymentCurrency) {
                    "Parent payment cannot cover a different subevent fee; reconcile payment before assignment"
                }
            }
        }
        existing.values.filter { target[it.account.id]?.childEventId != it.childEvent.id }.forEach { old ->
            current.childParticipants.firstOrNull { it.event.id == old.childEvent.id && it.account.id == old.account.id }?.let {
                if (it.status in ACTIVE_POOL) {
                    it.cancel()
                    it.cancellationReason = "GROUPIZE_REASSIGNED"
                    consentService.discardDrafts(it.id)
                }
            }
            if (target[old.account.id] == null) assignments.delete(old)
        }
        placements.forEach { placement ->
            val old = existing[placement.userId]
            if (old?.childEvent?.id == placement.childEventId) {
                old.placementLocked = placement.locked
                return@forEach
            }
            val child = current.children.single { it.id == placement.childEventId }
            val applicant = current.pool.single { it.account.id == placement.userId }
            val participation = current.childParticipants.firstOrNull { it.event.id == child.id && it.account.id == placement.userId }
                ?: EventParticipant(event = child, account = applicant.account, status = ParticipantStatus.JOINED,
                    joinedAt = LocalDateTime.now(clock))
            require(participation.status != ParticipantStatus.REMOVED) { "Restore removed participants before assigning them" }
            participation.status = ParticipantStatus.JOINED
            participation.cancelledAt = null
            participation.cancellationReason = null
            if (!consentService.prepareForConsent(child, participation, ParticipantStatus.JOINED)) {
                participation.initializePaymentStatus(child.paymentRequired)
            }
            if (applicant.paymentStatus == PaymentStatus.PAID && child.paymentRequired) {
                participation.paymentCreditParticipant = applicant
                participation.paymentStatus = PaymentStatus.PAID
            }
            participants.save(participation)
            if (old == null) {
                assignments.save(EventGroupAssignment(parentEvent = parent, childEvent = child, account = applicant.account,
                    placementLocked = placement.locked))
            } else {
                old.childEvent = child
                old.placementLocked = placement.locked
            }
        }
        parent.groupizeRevision++
        return persistedState(parent)
    }

    @Transactional(readOnly = true)
    fun family(actorId: Long, eventId: Long): Family {
        val event = eventService.getEvent(actorId, eventId)
        val actor = accounts.findById(actorId).orElseThrow { ResourceNotFoundException("Account not found") }
        val parent = event.parentEvent ?: event
        val children = events.findByParentEventIdOrderByIdAsc(parent.id!!).filter { eventService.canViewEvent(actor, it) }
        fun summary(item: Event) = FamilyEvent(item.id!!, item.title, item.status,
            participants.findByEventIdAndAccountId(item.id!!, actorId).orElse(null)?.status)
        return Family(if (event.parentEvent != null && eventService.canViewEvent(actor, parent)) summary(parent) else null,
            children.map(::summary))
    }

    private fun managed(actorId: Long, parentId: Long, lock: Boolean = false): Event {
        val actor = accounts.findById(actorId).orElseThrow { ResourceNotFoundException("Account not found") }
        val parent = (if (lock) events.findByIdForUpdate(parentId) else events.findById(parentId))
            .orElseThrow { ResourceNotFoundException("Event not found") }
        if (!eventService.canEditEvent(actor, parent)) throw ForbiddenException("Event management permission required")
        require(parent.parentEvent == null) { "Nested Groupize events are not supported" }
        require(parent.status != EventStatus.CANCELLED) { "Cancelled events cannot be grouped" }
        require(LocalDateTime.now(clock).isBefore(parent.startsAt)) { "Groupize is closed after the event starts" }
        return parent
    }

    private fun lockedSnapshot(parent: Event): Snapshot {
        val children = events.findByParentEventIdOrderByIdAsc(parent.id!!)
        children.forEach {
            events.findByIdForUpdate(it.id!!)
            entityManager.refresh(it)
        }
        participants.findForGroupizeUpdate(listOf(parent.id!!) + children.map { it.id!! })
        return snapshot(parent)
    }

    private fun snapshot(parent: Event): Snapshot {
        val children = events.findByParentEventIdOrderByIdAsc(parent.id!!)
        val pool = participants.findByEventId(parent.id!!).sortedBy { it.account.id }
        val childParticipants = children.flatMap { participants.findByEventId(it.id!!) }
        val memberCrews = (pool + childParticipants).map { it.account }.distinctBy { it.id }.associate { account ->
            account.id!! to memberships.findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE).orElse(null)?.crew
        }
        val crewIds = memberCrews.mapValues { it.value?.id }
        val affiliated = memberCrews.filterValues { it?.isKusbfAssociated() == true && it.isActive() }.keys
        val allowed = children.associate { child ->
            child.id!! to events.findEligibleCrews(child.id!!).map { it.id!! }.toSet()
        }
        val documents = (listOf(parent) + children).flatMap { event ->
            consents.findByEventIdOrderByDisplayOrderAscIdAsc(event.id!!).map { "${it.id}:${it.documentVersion}:${it.contentHash}" }
        }
        return Snapshot(parent, children, pool, childParticipants,
            assignments.findByParentEventIdOrderByAccountIdAsc(parent.id!!), crewIds, affiliated, allowed, documents)
    }

    private fun eligible(participant: EventParticipant): Boolean =
        participant.account.isActive() && participant.status in listOf(ParticipantStatus.JOINED, ParticipantStatus.PENDING)

    private fun validate(current: Snapshot, plan: List<Placement>) {
        require(current.parent.groupizeEnabled) { "Groupize is not enabled" }
        require(plan.size <= 5000) { "An allocation supports at most 5000 members" }
        require(plan.map { it.userId }.distinct().size == plan.size) { "Each applicant can belong to only one subevent" }
        val eligible = current.pool.filter(::eligible).associateBy { it.account.id!! }
        val children = current.children.associateBy { it.id!! }
        plan.forEach { placement ->
            require(eligible.containsKey(placement.userId)) { "Applicant is no longer eligible; refresh the pool" }
            val child = children[placement.childEventId] ?: throw IllegalArgumentException("Subevent does not belong to this parent")
            allocationRestriction(current, placement.userId, child)?.let { throw IllegalArgumentException(it) }
        }
        children.values.forEach { child ->
            val allocated = plan.filter { it.childEventId == child.id }
            val external = current.childParticipants.filter { participant ->
                participant.event.id == child.id && participant.status in ACTIVE_POOL &&
                    current.assignments.none { it.account.id == participant.account.id && it.childEvent.id == child.id }
                    && allocated.none { it.userId == participant.account.id }
            }
            require(!child.capacityLimited || allocated.size + external.size <= child.capacity) { "Subevent capacity exceeded" }
            if (child.crewMemberLimit != null) {
                val crewCounts = (allocated.map { it.userId } + external.map { it.account.id!! })
                    .mapNotNull { current.crewIds[it] }.groupingBy { it }.eachCount()
                require(crewCounts.values.none { it > child.crewMemberLimit!! }) { "Subevent crew member limit exceeded" }
            }
        }
    }

    private fun allocationRestriction(current: Snapshot, userId: Long, child: Event): String? = when {
        child.kusbfAssociated && userId !in current.affiliatedAccounts -> "Subevent requires membership in an active school-affiliated crew"
        child.visibilityType == VisibilityType.CREW_LIMITED && current.crewIds[userId] !in current.allowedCrewIds[child.id].orEmpty() ->
            "Applicant does not belong to an allowed subevent crew"
        child.status == EventStatus.CANCELLED -> "Cancelled subevents cannot receive applicants"
        child.organizerGroup.id != current.parent.organizerGroup.id -> "Subevent organizer does not match its parent"
        else -> null
    }

    private fun persistedState(parent: Event): State {
        val parentId = parent.id!!
        // MySQL stores timestamps at microsecond precision. Build the next token
        // from persisted values so a response can be used by the next request.
        entityManager.flush()
        entityManager.clear()
        return view(snapshot(events.findById(parentId).orElseThrow()))
    }

    private fun requireCurrent(current: Snapshot, token: String) {
        if (token != fingerprint(current)) throw GroupizeConflictException("The applicant pool or subevents changed; refresh and preview again")
    }

    private fun fingerprint(current: Snapshot): String {
        val data = buildString {
            (listOf(current.parent) + current.children).forEach {
                append("e:${it.id}:${it.version}:${it.groupizeRevision}:${it.status}:${it.capacity}:${it.capacityLimited};")
            }
            (current.pool + current.childParticipants).sortedBy { it.id }.forEach {
                append("p:${it.id}:${it.status}:${it.paymentStatus}:${it.consentCompletedAt}:${it.consentDueAt}:${it.account.status}:${current.crewIds[it.account.id]}:${it.paymentCreditParticipant?.id};")
            }
            append(current.affiliatedAccounts.sorted().joinToString(","))
            current.allowedCrewIds.toSortedMap().forEach { (id, crews) -> append("c:$id:${crews.sorted()};") }
            append(current.documents.joinToString(";"))
            current.assignments.forEach { append("a:${it.account.id}:${it.childEvent.id}:${it.placementLocked};") }
        }
        return MessageDigest.getInstance("SHA-256").digest(data.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun view(current: Snapshot): State = State(current.parent.id!!, current.parent.title,
        current.parent.groupizeEnabled, if (current.parent.capacityLimited) current.parent.capacity else null,
        fingerprint(current), current.children.map { Child(it.id!!, it.title, if (it.capacityLimited) it.capacity else null,
            it.startsAt, it.status, it.planningMode) },
        current.pool.map { applicant -> Applicant(applicant.account.id!!,
            profiles.findByAccount(applicant.account).orElse(null)?.displayName ?: applicant.account.publicCode ?: "Member",
            applicant.status, eligible(applicant), current.crewIds[applicant.account.id], applicant.paymentStatus,
            current.assignments.firstOrNull { it.account.id == applicant.account.id }?.let { assignment ->
                current.childParticipants.firstOrNull { it.account.id == applicant.account.id && it.event.id == assignment.childEvent.id }?.status
            }) }, current.assignments.map { Placement(it.account.id!!, it.childEvent.id!!, it.placementLocked) })

    private data class Snapshot(val parent: Event, val children: List<Event>, val pool: List<EventParticipant>,
        val childParticipants: List<EventParticipant>, val assignments: List<EventGroupAssignment>, val crewIds: Map<Long, Long?>,
        val affiliatedAccounts: Set<Long>, val allowedCrewIds: Map<Long, Set<Long>>, val documents: List<String>)
    data class ChildCommand(val title: String? = null, val capacity: Int? = null, val capacityLimited: Boolean? = null)
    data class Placement(val userId: Long, val childEventId: Long, val locked: Boolean = false)
    data class Plan(val revisionToken: String, val placements: List<Placement>, val unassignedUserIds: List<Long>)
    data class State(val parentEventId: Long, val parentTitle: String, val enabled: Boolean, val maximumApplicants: Int?,
        val revisionToken: String, val children: List<Child>, val applicants: List<Applicant>, val placements: List<Placement>)
    data class Child(val id: Long, val title: String, val capacity: Int?, val startsAt: LocalDateTime,
        val status: EventStatus, val planningMode: EventPlanningMode)
    data class Applicant(val userId: Long, val name: String, val status: ParticipantStatus, val eligible: Boolean,
        val crewId: Long?, val paymentStatus: PaymentStatus?, val childStatus: ParticipantStatus?)
    data class FamilyEvent(val id: Long, val title: String, val status: EventStatus, val currentUserStatus: ParticipantStatus?)
    data class Family(val parent: FamilyEvent?, val children: List<FamilyEvent>)
    companion object {
        val ACTIVE_POOL = listOf(ParticipantStatus.JOINED, ParticipantStatus.PENDING, ParticipantStatus.CONSENT_PENDING)
    }
}

class GroupizeConflictException(message: String) : RuntimeException(message)
