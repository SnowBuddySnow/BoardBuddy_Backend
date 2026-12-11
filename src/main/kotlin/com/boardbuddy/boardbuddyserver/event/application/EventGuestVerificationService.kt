package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.application.InvalidPhoneVerificationCodeException
import com.boardbuddy.boardbuddyserver.account.application.SignupPolicyService
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestLink
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestPhoneChallenge
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventConsentItemRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestLinkRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestPhoneChallengeRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestPhoneRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.LocalDateTime
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

@Service
class EventGuestVerificationService(
    private val events: EventRepository,
    private val accounts: AccountRepository,
    private val eventService: EventService,
    private val access: EventGuestLinkRepository,
    private val challenges: EventGuestPhoneChallengeRepository,
    private val phones: EventGuestPhoneRepository,
    private val applications: EventGuestApplicationRepository,
    private val consentItems: EventConsentItemRepository,
    private val phoneHash: EventGuestPhoneHash,
    private val sender: PhoneVerificationSender,
    private val authProperties: FoundationAuthProperties,
    private val clock: Clock,
    private val signupPolicyService: SignupPolicyService,
    transactionManager: PlatformTransactionManager,
    @Value("\${boardbuddy.features.event-guest-verification-enabled:false}") private val enabled: Boolean
) {
    private val random = SecureRandom()
    private val reserveChallenge = TransactionTemplate(transactionManager).apply {
        isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
    }

    @Transactional(readOnly = true)
    fun settings(accountId: Long, eventId: Long): Settings {
        if (!enabled) return Settings(false, false, false, null, null)
        val event = events.findById(eventId).orElseThrow { ResourceNotFoundException("Event not found") }
        requireManager(accountId, event)
        val now = now()
        val active = activeAccess(eventId, now)
        return Settings(true, canIssue(event, now), active != null, active?.expiresAt, active?.optionalQuestion)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun issue(accountId: Long, eventId: Long, question: String? = null): IssuedLink {
        requireEnabled()
        val event = lockEvent(eventId)
        requireManager(accountId, event)
        val issuedAt = now()
        check(canIssue(event, issuedAt)) { "Event is not eligible for guest verification" }
        val token = token()
        access.findByEventIdAndRevokedAtIsNull(eventId)?.let {
            it.revokedAt = issuedAt
            access.flush()
        }
        val revision = (access.lastRevision(eventId) ?: 0L) + 1L
        val link = access.save(EventGuestLink(
            eventId, revision, digest(token), issuedAt, event.startsAt, question?.trim()?.takeIf { it.isNotEmpty() }
        ))
        return IssuedLink(token, link.expiresAt)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun revoke(accountId: Long, eventId: Long) {
        requireEnabled()
        requireManager(accountId, lockEvent(eventId))
        access.findByEventIdAndRevokedAtIsNull(eventId)?.revokedAt = now()
    }

    @Transactional(readOnly = true)
    fun preview(linkToken: String): Preview {
        val (link, event) = resolveLink(linkToken)
        if (!isEligible(event) || event.status == EventStatus.CANCELLED) throw unavailableLink()
        val now = now()
        val registration = when {
            event.status == EventStatus.DRAFT -> Registration.UPCOMING
            event.status != EventStatus.OPEN || !now.isBefore(event.startsAt) -> Registration.CLOSED
            event.applicationStartsAt?.isAfter(now) == true -> Registration.UPCOMING
            else -> Registration.OPEN
        }
        return Preview(event.title, event.startsAt, event.applicationStartsAt, event.locationName, registration, link.optionalQuestion)
    }

    fun start(linkToken: String?, rawPhone: String, receiptCode: String? = null): PhoneVerificationService.ChallengeStarted {
        val phone = PhoneVerificationService.normalizeKoreanMobile(rawPhone)
        val normalizedHash = phoneHash.lookup(phone)
        val config = authProperties.phoneVerification
        val code = PhoneVerificationService.generateCode(random)

        // Commit the quota reservation before contacting the SMS provider. A slow or ambiguous
        // send cannot hold the event lock or allow a retry to bypass its cooldown.
        val challenge = checkNotNull(reserveChallenge.execute {
            val scope = verificationScope(linkToken, receiptCode)
            val now = now()
            if (scope.applicationNumber == null) {
                signupPolicyService.requirePhoneAllowed(phone)
                requireOpen(scope.event, now)
            }
            else if (scope.recordedFingerprint != normalizedHash) throw unavailableLink()
            phones.lockIdentity(normalizedHash, phone.takeLast(4))
            if (challenges.countByPhoneFingerprintAndCreatedAtAfter(normalizedHash, now.minusDays(1)) >= config.maxRequestsPerDay ||
                challenges.countByEventIdAndCreatedAtAfter(scope.event.id!!, now.minusDays(1)) >= MAX_DAILY_EVENT_REQUESTS) {
                throw EventGuestVerificationRateLimitException(86_400)
            }
            if (config.minRequestIntervalSeconds > 0 &&
                challenges.countByPhoneFingerprintAndCreatedAtAfter(normalizedHash, now.minusSeconds(config.minRequestIntervalSeconds.toLong())) > 0) {
                throw EventGuestVerificationRateLimitException(config.minRequestIntervalSeconds)
            }
            if (challenges.countByEventIdAndCreatedAtAfter(scope.event.id!!, now.minusMinutes(1)) >= MAX_EVENT_REQUESTS_PER_MINUTE) {
                throw EventGuestVerificationRateLimitException(60)
            }
            val id = UUID.randomUUID().toString()
            challenges.invalidateCodes(scope.event.id!!, scope.linkRevision, scope.applicationNumber, normalizedHash, now)
            challenges.save(EventGuestPhoneChallenge(
                id = id, eventId = scope.event.id!!, linkRevision = scope.linkRevision,
                applicationNumber = scope.applicationNumber, phoneFingerprint = normalizedHash,
                codeHash = phoneHash.code(id, code),
                createdAt = now, expiresAt = now.plusSeconds(config.codeTtlSeconds)
            ))
        })
        sender.sendVerificationCode(phone, code)
        val remaining = Duration.between(now(), challenge.expiresAt).seconds.coerceAtLeast(0)
        return PhoneVerificationService.ChallengeStarted(challenge.id, remaining, config.minRequestIntervalSeconds)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = [InvalidPhoneVerificationCodeException::class])
    fun confirm(linkToken: String?, challengeId: String, code: String, receiptCode: String? = null): VerifiedPhone {
        val scope = verificationScope(linkToken, receiptCode)
        val now = now()
        if (scope.applicationNumber == null) requireOpen(scope.event, now)
        val challenge = challenges.findById(challengeId)
            .filter { it.eventId == scope.event.id && it.linkRevision == scope.linkRevision &&
                it.applicationNumber == scope.applicationNumber }
            .orElseThrow { InvalidPhoneVerificationCodeException() }
        val expected = challenge.codeHash
        if (expected == null || !now.isBefore(challenge.expiresAt)
            || challenge.failedAttempts >= authProperties.phoneVerification.maxAttempts) {
            throw InvalidPhoneVerificationCodeException()
        }
        val submitted = phoneHash.code(challengeId, code)
        if (!MessageDigest.isEqual(expected.toByteArray(), submitted.toByteArray())) {
            challenge.failedAttempts++
            throw InvalidPhoneVerificationCodeException()
        }
        val proof = token()
        challenge.codeHash = null
        challenge.proofHash = digest(proof)
        challenge.proofExpiresAt = minOf(now.plusMinutes(15), scope.expiresAt ?: now.plusMinutes(15))
        return VerifiedPhone(proof, challenge.proofExpiresAt!!)
    }

    internal fun applicationLink(token: String): Pair<EventGuestLink, Event> = resolveLink(token, lock = true)

    /** Queue polls must not take the event row lock that applications use. */
    internal fun applicationLinkForQueue(token: String): Pair<EventGuestLink, Event> = resolveLink(token, lock = false)

    /** Keeps a queued applicant's proof usable while they are actively waiting, within the link's lifetime. */
    internal fun keepProofAlive(proof: EventGuestPhoneChallenge, link: EventGuestLink) {
        val extended = minOf(now().plusMinutes(15), link.expiresAt)
        if (proof.proofExpiresAt == null || proof.proofExpiresAt!!.isBefore(extended)) proof.proofExpiresAt = extended
    }

    internal fun verifiedProof(proofToken: String): EventGuestPhoneChallenge {
        requireEnabled()
        if (!TOKEN_PATTERN.matches(proofToken)) throw invalidProof()
        return challenges.findByProofHash(digest(proofToken))
            ?.takeIf { it.proofExpiresAt?.isAfter(now()) == true }
            ?: throw invalidProof()
    }

    internal fun requirePublicApplicationsOpen(event: Event) = requireOpen(event, now())

    internal fun requireManagerAccess(accountId: Long, event: Event) = requireManager(accountId, event)

    private fun verificationScope(linkToken: String?, receiptCode: String?): VerificationScope {
        if (linkToken != null && receiptCode == null) {
            val (link, event) = resolveLink(linkToken, lock = true)
            return VerificationScope(event, linkRevision = link.revision, expiresAt = minOf(link.expiresAt, event.startsAt))
        }
        require(linkToken == null && receiptCode != null) { "Select an event link or a receipt code" }
        requireEnabled()
        val code = receiptCode.trim().uppercase(java.util.Locale.ROOT)
        if (!RECEIPT_PATTERN.matches(code)) throw unavailableLink()
        val eventId = applications.findEventIdForReceipt(code) ?: throw unavailableLink()
        val event = events.findByIdForUpdate(eventId).orElseThrow(::unavailableLink)
        val application = applications.findByPublicCode(code) ?: throw unavailableLink()
        val fingerprint = application.phoneFingerprint ?: throw unavailableLink()
        return VerificationScope(event, applicationNumber = application.applicationNumber, recordedFingerprint = fingerprint)
    }

    private data class VerificationScope(
        val event: Event,
        val linkRevision: Long? = null,
        val applicationNumber: Long? = null,
        val recordedFingerprint: String? = null,
        val expiresAt: LocalDateTime? = null
    )

    // Requests remain available for the rolling rate limit before cleanup.
    @Transactional
    fun removeOldChallenges() {
        val cutoff = now().minusDays(1)
        challenges.deleteOlderThan(cutoff)
        applications.redactExpiredDetails(now().minusDays(30))
        phones.deleteUnreferenced()
    }

    private fun requireManager(accountId: Long, event: Event) {
        val account = accounts.findById(accountId).orElseThrow { ResourceNotFoundException("Account not found") }
        if (!eventService.canEditEvent(account, event)) throw ForbiddenException("Event management permission required")
    }

    private fun resolveLink(token: String, lock: Boolean = false): Pair<EventGuestLink, Event> {
        requireEnabled()
        if (!TOKEN_PATTERN.matches(token)) throw unavailableLink()
        val hash = digest(token)
        // Read only the ID before locking so link rotation is observed on the following lookup.
        val id = access.findEventIdForToken(hash) ?: throw unavailableLink()
        val event = (if (lock) events.findByIdForUpdate(id) else events.findById(id)).orElseThrow(::unavailableLink)
        val link = activeAccess(id, now())?.takeIf { it.tokenHash == hash } ?: throw unavailableLink()
        return link to event
    }

    private fun activeAccess(eventId: Long, now: LocalDateTime): EventGuestLink? =
        access.findByEventIdAndRevokedAtIsNull(eventId)?.takeIf { now.isBefore(it.expiresAt) }

    private fun lockEvent(eventId: Long): Event =
        events.findByIdForUpdate(eventId).orElseThrow { ResourceNotFoundException("Event not found") }

    private fun canIssue(event: Event, now: LocalDateTime): Boolean =
        isEligible(event) && event.status in setOf(EventStatus.DRAFT, EventStatus.OPEN) && now.isBefore(event.startsAt)

    private fun isEligible(event: Event): Boolean =
        event.parentEvent == null && !event.groupizeEnabled && !event.isPaymentRequired() &&
            !event.isKusbfAssociated() && event.crewMemberLimit == null &&
            event.visibilityType in setOf(VisibilityType.PUBLIC, VisibilityType.LINK_ONLY) &&
            event.joinPolicy in setOf(JoinPolicy.INSTANT, JoinPolicy.APPROVAL_REQUIRED) &&
            !consentItems.existsByEventIdAndRequiredTrue(event.id!!)

    private fun requireOpen(event: Event, now: LocalDateTime) {
        check(canIssue(event, now) && event.status == EventStatus.OPEN && event.applicationStartsAt?.isAfter(now) != true) {
            "Guest verification is not open for this event"
        }
    }

    private fun requireEnabled() {
        if (!enabled) throw unavailableLink()
    }

    private fun invalidProof() = ForbiddenException("A fresh phone verification is required")

    private fun unavailableLink() = ResourceNotFoundException("Event guest link is not available")

    private fun now(): LocalDateTime = LocalDateTime.now(clock)

    private fun token(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

    private fun digest(value: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    data class Settings(
        val available: Boolean, val canIssue: Boolean, val linkActive: Boolean,
        val expiresAt: LocalDateTime?, val optionalQuestion: String?
    )
    data class IssuedLink(val linkToken: String, val expiresAt: LocalDateTime)
    data class Preview(
        val title: String,
        val startsAt: LocalDateTime,
        val applicationStartsAt: LocalDateTime?,
        val locationName: String?,
        val registration: Registration,
        val optionalQuestion: String?
    )
    data class VerifiedPhone(val proofToken: String, val expiresAt: LocalDateTime)
    enum class Registration { UPCOMING, OPEN, CLOSED }

    private companion object {
        val RECEIPT_PATTERN = Regex("EG-[0-9ABCDEFGHJKMNPQRSTVWXYZ]{8}")
        val TOKEN_PATTERN = Regex("[A-Za-z0-9_-]{43}")
        const val MAX_EVENT_REQUESTS_PER_MINUTE = 30
        const val MAX_DAILY_EVENT_REQUESTS = 500
    }
}

class EventGuestVerificationRateLimitException(val retryAfterSeconds: Int) :
    RuntimeException("Event guest phone verification request limit exceeded")


@Component
@ConditionalOnProperty(prefix = "boardbuddy.background-jobs", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class EventGuestVerificationCleanup(private val service: EventGuestVerificationService) {
    @Scheduled(fixedDelay = 3_600_000, initialDelay = 3_600_000)
    fun removeOldChallenges() = service.removeOldChallenges()
}
