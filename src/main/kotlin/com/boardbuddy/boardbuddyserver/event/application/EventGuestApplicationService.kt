package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestApplication
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationRepository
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
    private val events: EventRepository,
    private val members: EventParticipantRepository,
    private val phones: VerifiedPhoneIdentityRepository,
    private val phoneHash: EventGuestPhoneHash,
    private val eventService: EventService,
    private val clock: Clock
) {
    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun apply(command: ApplicationCommand): ApplicationView {
        val (link, event) = verification.applicationLink(command.linkToken)
        val proof = verification.verifiedProof(command.proofToken)
        val phone = PhoneVerificationService.normalizeKoreanMobile(command.phoneNumber)
        val hash = phoneHash.lookup(phone)
        if (proof.eventId != event.id || proof.linkHash != link.linkHash ||
            proof.receiptCode != null || proof.phoneHash != hash) throw invalidAccess()
        val id = event.id!!
        guests.findByEventIdAndPhoneHash(id, hash)?.let { return view(it, event) }
        verification.requirePublicApplicationsOpen(event)
        require(command.privacyVersion == PRIVACY_VERSION) { "Current privacy consent is required" }
        val account = phones.findByNormalizedPhoneNumber(phone).orElse(null)?.account
        if (account != null && members.existsByEventIdAndAccountIdAndStatusIn(id, account.id!!, BLOCKING_MEMBER_STATUSES)) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "A member application already exists")
        }
        requireAvailableCapacity(event)
        val answer = command.answer?.trim()?.takeIf { it.isNotEmpty() }
        require(answer == null || link.optionalQuestion != null) { "The event has no optional question" }
        return view(guests.save(EventGuestApplication(
            eventId = id, phoneHash = hash, phoneLastDigits = phone.takeLast(4),
            name = requiredText(command.name), school = requiredText(command.school), crew = requiredText(command.crew),
            question = link.optionalQuestion, answer = answer, privacyVersion = command.privacyVersion,
            appliedAt = now(), status = if (event.joinPolicy == JoinPolicy.APPROVAL_REQUIRED) ParticipantStatus.PENDING else ParticipantStatus.JOINED
        )), event)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun lookup(receiptCode: String, proofToken: String, linkToken: String?): ApplicationView {
        val (guest, event) = ownedApplication(receiptCode, proofToken, linkToken)
        return view(guest, event)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun cancel(receiptCode: String, proofToken: String, linkToken: String?): ApplicationView {
        val (guest, event) = ownedApplication(receiptCode, proofToken, linkToken)
        if (guest.status == ParticipantStatus.CANCELLED) return view(guest, event)
        if (!canCancel(guest, event)) throw ResponseStatusException(HttpStatus.CONFLICT, "The application can no longer be cancelled")
        guest.status = ParticipantStatus.CANCELLED
        return view(guest, event)
    }

    @Transactional(readOnly = true)
    fun roster(accountId: Long, eventId: Long): List<ApplicationView> {
        val event = events.findById(eventId).orElseThrow { ResourceNotFoundException("Event not found") }
        verification.requireManagerAccess(accountId, event)
        return guests.findByEventIdOrderByAppliedAtDescIdDesc(eventId).map { view(it, event) }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun updateStatus(accountId: Long, eventId: Long, code: String, target: ParticipantStatus): ApplicationView {
        val event = lockEvent(eventId)
        verification.requireManagerAccess(accountId, event)
        val guest = guests.findByPublicCode(code)?.takeIf { it.eventId == eventId }
            ?: throw ResourceNotFoundException("Guest application not found")
        if (guest.status == target) return view(guest, event)
        check(guest.status in EventGuestApplication.ACTIVE_STATUSES) { "Guest application is no longer active" }
        check(event.status != EventStatus.CANCELLED) { "Event is cancelled" }
        when (target) {
            ParticipantStatus.JOINED -> {
                check(guest.status == ParticipantStatus.PENDING && now().isBefore(event.startsAt)) { "Approval is closed" }
                requireAvailableCapacity(event)
            }
            ParticipantStatus.REMOVED -> Unit
            else -> throw IllegalArgumentException("Invalid guest application status")
        }
        guest.status = target
        return view(guest, event)
    }

    private fun ownedApplication(receiptCode: String, proofToken: String, linkToken: String?): Pair<EventGuestApplication, Event> {
        val code = receiptCode.trim().uppercase(Locale.ROOT)
        val proof = verification.verifiedProof(proofToken)
        val event = if (linkToken == null) {
            if (proof.receiptCode != code) throw invalidAccess()
            lockEvent(proof.eventId)
        } else {
            val (link, linkedEvent) = verification.applicationLink(linkToken)
            if (proof.receiptCode != null || proof.linkHash != link.linkHash || proof.eventId != link.eventId) throw invalidAccess()
            linkedEvent
        }
        val guest = guests.findByPublicCode(code)?.takeIf { it.eventId == event.id && it.phoneHash == proof.phoneHash }
            ?: throw invalidAccess()
        return guest to event
    }

    private fun requireAvailableCapacity(event: Event) {
        if (event.capacityLimited && eventService.getJoinedCount(event.id!!) >= event.capacity) {
            throw ResponseStatusException(HttpStatus.CONFLICT, "Event capacity exceeded")
        }
    }

    private fun lockEvent(id: Long): Event =
        events.findByIdForUpdate(id).orElseThrow { ResourceNotFoundException("Event not found") }

    private fun canCancel(guest: EventGuestApplication, event: Event): Boolean =
        guest.status in EventGuestApplication.ACTIVE_STATUSES && event.status != EventStatus.CANCELLED && now().isBefore(event.startsAt)

    private fun view(guest: EventGuestApplication, event: Event) = ApplicationView(
        checkNotNull(guest.publicCode), event.title, event.startsAt, guest.name, guest.school, guest.crew,
        guest.phoneLastDigits?.let { "010-****-$it" }, guest.question, guest.answer,
        guest.status, guest.appliedAt, canCancel(guest, event),
        guest.status == ParticipantStatus.PENDING && event.status != EventStatus.CANCELLED && now().isBefore(event.startsAt),
        event.status == EventStatus.CANCELLED
    )

    private fun requiredText(value: String) = value.trim().also { require(it.isNotEmpty()) { "Required application information is missing" } }
    private fun invalidAccess() = ForbiddenException("A fresh phone verification is required")
    private fun now() = LocalDateTime.now(clock)

    data class ApplicationCommand(
        val linkToken: String, val proofToken: String, val phoneNumber: String,
        val name: String, val school: String, val crew: String, val answer: String?, val privacyVersion: Int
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
