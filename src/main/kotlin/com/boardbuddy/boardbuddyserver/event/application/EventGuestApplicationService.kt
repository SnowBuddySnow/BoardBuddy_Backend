package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService
import com.boardbuddy.boardbuddyserver.account.application.SignupPolicyService
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestApplication
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestApplicationState
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationRepository.RosterEntry
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationStateRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.time.Clock
import java.time.LocalDateTime
import java.util.Locale

@Service
class EventGuestApplicationService(
    private val verification: EventGuestVerificationService,
    private val guests: EventGuestApplicationRepository,
    private val states: EventGuestApplicationStateRepository,
    private val events: EventRepository,
    private val members: EventParticipantRepository,
    private val phones: VerifiedPhoneIdentityRepository,
    private val phoneHash: EventGuestPhoneHash,
    private val eventService: EventService,
    private val clock: Clock,
    private val signupPolicyService: SignupPolicyService,
    private val admission: ApplicationAdmissionService? = null
) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun admissionStatus(linkToken: String, proofToken: String, action: ApplicationAdmissionService.Action): ApplicationAdmissionService.View {
        val (link, event) = verification.applicationLinkForQueue(linkToken)
        val proof = verification.verifiedProof(proofToken)
        if (proof.eventId != event.id || proof.linkRevision != link.revision || proof.applicationNumber != null) throw invalidAccess()
        if (action != ApplicationAdmissionService.Action.LEAVE) verification.requirePublicApplicationsOpen(event)
        // Legacy links verify phones only after opening, so this path never waits before opening.
        val view = checkNotNull(admission).update(ApplicationAdmissionService.eventScope(event.id!!),
            ApplicationAdmissionService.phonePrincipal(proof.phoneFingerprint), action)
        if (view.status in ApplicationAdmissionService.LIVE) verification.keepProofAlive(proof, link)
        return view
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun apply(command: ApplicationCommand): ApplicationView {
        val (link, event) = verification.applicationLink(command.linkToken)
        val proof = verification.verifiedProof(command.proofToken)
        val phone = PhoneVerificationService.normalizeKoreanMobile(command.phoneNumber)
        val hash = phoneHash.lookup(phone)
        if (proof.eventId != event.id || proof.linkRevision != link.revision ||
            proof.applicationNumber != null || proof.phoneFingerprint != hash) throw invalidAccess()
        val id = event.id!!
        guests.findByEventIdAndPhoneFingerprint(id, hash)?.let {
            return view(entry(it, event), event)
        }
        signupPolicyService.requirePhoneAllowed(phone)
        verification.requirePublicApplicationsOpen(event)
        require(command.privacyVersion == PRIVACY_VERSION) { "Current privacy consent is required" }
        val account = phones.findByNormalizedPhoneNumber(phone).orElse(null)?.account
        if (account != null && members.existsByEventIdAndAccountIdAndStatusIn(id, account.id!!, BLOCKING_MEMBER_STATUSES)) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "A member application already exists")
        }
        admission?.requireTicket(ApplicationAdmissionService.eventScope(id), ApplicationAdmissionService.phonePrincipal(hash), command.admissionTicket)
        requireAvailableCapacity(event)
        val answer = command.answer?.trim()?.takeIf { it.isNotEmpty() }
        require(answer == null || link.optionalQuestion != null) { "The event has no optional question" }
        val appliedAt = now()
        val guest = guests.saveAndFlush(EventGuestApplication(
            eventId = id, applicationNumber = (guests.lastNumber(id) ?: 0L) + 1L,
            linkRevision = link.revision, phoneFingerprint = hash,
            name = requiredText(command.name), school = requiredText(command.school), crew = requiredText(command.crew),
            answer = answer, privacyVersion = command.privacyVersion
        ))
        val initial = if (event.joinPolicy == JoinPolicy.APPROVAL_REQUIRED) ParticipantStatus.PENDING else ParticipantStatus.JOINED
        states.save(EventGuestApplicationState(id, guest.applicationNumber, 1L, initial, appliedAt, null))
        return view(entry(guest, event), event)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun lookup(receiptCode: String, proofToken: String, linkToken: String?): ApplicationView {
        val (guest, event) = ownedApplication(receiptCode, proofToken, linkToken)
        return view(entry(guest, event), event)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun cancel(receiptCode: String, proofToken: String, linkToken: String?): ApplicationView {
        val (guest, event) = ownedApplication(receiptCode, proofToken, linkToken)
        val current = entry(guest, event)
        if (current.state.status == ParticipantStatus.CANCELLED) return view(current, event)
        if (!canCancel(current, event)) throw ResponseStatusException(HttpStatus.CONFLICT, "The application can no longer be cancelled")
        appendState(current.state, ParticipantStatus.CANCELLED, null)
        return view(entry(guest, event), event)
    }

    @Transactional(readOnly = true)
    fun roster(accountId: Long, eventId: Long): List<ApplicationView> {
        val event = events.findById(eventId).orElseThrow { ResourceNotFoundException("Event not found") }
        verification.requireManagerAccess(accountId, event)
        return guests.roster(eventId).map { view(it, event) }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateStatus(accountId: Long, eventId: Long, code: String, target: ParticipantStatus): ApplicationView {
        val event = lockEvent(eventId)
        verification.requireManagerAccess(accountId, event)
        val guest = guests.findByPublicCode(code)?.takeIf { it.eventId == eventId }
            ?: throw ResourceNotFoundException("Guest application not found")
        val current = entry(guest, event)
        if (current.state.status == target) return view(current, event)
        check(current.state.status in EventGuestApplication.ACTIVE_STATUSES) { "Guest application is no longer active" }
        check(event.status != EventStatus.CANCELLED) { "Event is cancelled" }
        when (target) {
            ParticipantStatus.JOINED -> {
                check(current.state.status == ParticipantStatus.PENDING && now().isBefore(event.startsAt)) { "Approval is closed" }
                requireAvailableCapacity(event)
            }
            ParticipantStatus.REMOVED -> Unit
            else -> throw IllegalArgumentException("Invalid guest application status")
        }
        appendState(current.state, target, accountId)
        return view(entry(guest, event), event)
    }

    private fun ownedApplication(receiptCode: String, proofToken: String, linkToken: String?): Pair<EventGuestApplication, Event> {
        val code = receiptCode.trim().uppercase(Locale.ROOT)
        val proof = verification.verifiedProof(proofToken)
        val event = if (linkToken == null) {
            if (proof.applicationNumber == null) throw invalidAccess()
            lockEvent(proof.eventId)
        } else {
            val (link, linkedEvent) = verification.applicationLink(linkToken)
            if (proof.applicationNumber != null || proof.linkRevision != link.revision || proof.eventId != link.eventId) throw invalidAccess()
            linkedEvent
        }
        val guest = guests.findByPublicCode(code)?.takeIf {
            it.eventId == event.id && it.phoneFingerprint == proof.phoneFingerprint &&
                (proof.applicationNumber == null || it.applicationNumber == proof.applicationNumber)
        } ?: throw invalidAccess()
        return guest to event
    }

    private fun entry(guest: EventGuestApplication, event: Event): RosterEntry =
        checkNotNull(guests.rosterEntry(event.id!!, guest.applicationNumber)) { "Guest application has no state" }

    private fun appendState(previous: EventGuestApplicationState, status: ParticipantStatus, accountId: Long?) {
        states.save(EventGuestApplicationState(
            previous.eventId, previous.applicationNumber, previous.revision + 1L, status, now(), accountId
        ))
    }

    private fun requireAvailableCapacity(event: Event) {
        if (event.capacityLimited && eventService.getJoinedCount(event.id!!) >= event.capacity) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Event capacity exceeded")
        }
    }

    private fun lockEvent(id: Long): Event =
        events.findByIdForUpdate(id).orElseThrow { ResourceNotFoundException("Event not found") }

    private fun canCancel(entry: RosterEntry, event: Event): Boolean =
        entry.state.status in EventGuestApplication.ACTIVE_STATUSES && event.status != EventStatus.CANCELLED && now().isBefore(event.startsAt)

    private fun view(entry: RosterEntry, event: Event): ApplicationView {
        val guest = entry.application
        val status = entry.state.status
        return ApplicationView(
            checkNotNull(guest.publicCode), event.title, event.startsAt, guest.name, guest.school, guest.crew,
            entry.lastDigits?.let { "***-****-$it" }, entry.question.takeIf { guest.phoneFingerprint != null },
            guest.answer, status, entry.appliedAt, canCancel(entry, event),
            status == ParticipantStatus.PENDING && event.status != EventStatus.CANCELLED && now().isBefore(event.startsAt),
            event.status == EventStatus.CANCELLED
        )
    }

    private fun requiredText(value: String) = value.trim().also { require(it.isNotEmpty()) { "Required application information is missing" } }
    private fun invalidAccess() = ForbiddenException("A fresh phone verification is required")
    private fun now() = LocalDateTime.now(clock)

    data class ApplicationCommand(
        val linkToken: String, val proofToken: String, val phoneNumber: String,
        val name: String, val school: String, val crew: String, val answer: String?, val privacyVersion: Int,
        val admissionTicket: String? = null
    )

    data class ApplicationView(
        val receiptCode: String, val eventTitle: String, val startsAt: LocalDateTime,
        val name: String?, val school: String?, val crew: String?, val maskedPhone: String?,
        val question: String?, val answer: String?, val status: ParticipantStatus, val appliedAt: LocalDateTime,
        val canCancel: Boolean, val canApprove: Boolean, val eventCancelled: Boolean
    )

    companion object {
        const val PRIVACY_VERSION = 1
        private val BLOCKING_MEMBER_STATUSES = EventGuestApplication.ACTIVE_STATUSES +
            listOf(ParticipantStatus.CONSENT_PENDING, ParticipantStatus.REMOVED)
    }
}
