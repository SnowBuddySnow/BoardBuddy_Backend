package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.application.InvalidPhoneVerificationCodeException
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestAccess
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestPhoneChallenge
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestAccessRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestPhoneChallengeRepository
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
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Service
class EventGuestVerificationService(
    private val events: EventRepository,
    private val accounts: AccountRepository,
    private val eventService: EventService,
    private val access: EventGuestAccessRepository,
    private val challenges: EventGuestPhoneChallengeRepository,
    private val sender: PhoneVerificationSender,
    private val authProperties: FoundationAuthProperties,
    private val clock: Clock,
    transactionManager: PlatformTransactionManager,
    @Value("\${boardbuddy.features.event-guest-verification-enabled:false}") private val enabled: Boolean
) {
    private val random = SecureRandom()
    private val reserveChallenge = TransactionTemplate(transactionManager).apply {
        isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
    }

    @Transactional(readOnly = true)
    fun settings(accountId: Long, eventId: Long): Settings {
        if (!enabled) return Settings(false, false, false, null)
        val event = events.findById(eventId).orElseThrow { ResourceNotFoundException("Event not found") }
        requireManager(accountId, event)
        val now = now()
        val active = activeAccess(eventId, now)
        return Settings(true, canIssue(event, now), active != null, active?.expiresAt)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun issue(accountId: Long, eventId: Long): IssuedLink {
        requireEnabled()
        val event = lockEvent(eventId)
        requireManager(accountId, event)
        check(canIssue(event, now())) { "Event is not eligible for guest verification" }
        val token = token()
        val linkHash = digest(token)
        val link = access.findById(eventId).orElseGet { EventGuestAccess(eventId, linkHash, event.startsAt) }
        link.linkHash = linkHash
        link.expiresAt = event.startsAt
        access.save(link)
        return IssuedLink(token, link.expiresAt)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun revoke(accountId: Long, eventId: Long) {
        requireEnabled()
        requireManager(accountId, lockEvent(eventId))
        access.findById(eventId).ifPresent { access.delete(it) }
    }

    @Transactional(readOnly = true)
    fun preview(linkToken: String): Preview {
        val (_, event) = resolveLink(linkToken)
        if (!isEligible(event) || event.status == EventStatus.CANCELLED) throw unavailableLink()
        val now = now()
        val registration = when {
            event.status == EventStatus.DRAFT -> Registration.UPCOMING
            event.status != EventStatus.OPEN || !now.isBefore(event.startsAt) -> Registration.CLOSED
            event.applicationStartsAt?.isAfter(now) == true -> Registration.UPCOMING
            else -> Registration.OPEN
        }
        return Preview(event.title, event.startsAt, event.applicationStartsAt, event.locationName, registration)
    }

    fun start(linkToken: String, rawPhone: String): PhoneVerificationService.ChallengeStarted {
        val phone = PhoneVerificationService.normalizeKoreanMobile(rawPhone)
        val phoneHash = protectedHash("event-guest-phone", phone)
        val config = authProperties.phoneVerification
        val code = PhoneVerificationService.generateCode(random)

        // Commit the quota reservation before contacting the SMS provider. A slow or ambiguous
        // send cannot hold the event lock or allow a retry to bypass its cooldown.
        val challenge = checkNotNull(reserveChallenge.execute {
            val (link, event) = resolveLink(linkToken, lock = true)
            val now = now()
            requireOpen(event, now)
            challenges.lockPhoneRequests(phoneHash, now)
            if (challenges.countByPhoneHashAndCreatedAtAfter(phoneHash, now.minusDays(1)) >= config.maxRequestsPerDay ||
                challenges.countByEventIdAndCreatedAtAfter(link.eventId, now.minusDays(1)) >= MAX_DAILY_EVENT_REQUESTS) {
                throw EventGuestVerificationRateLimitException(86_400)
            }
            if (config.minRequestIntervalSeconds > 0 &&
                challenges.countByPhoneHashAndCreatedAtAfter(phoneHash, now.minusSeconds(config.minRequestIntervalSeconds.toLong())) > 0) {
                throw EventGuestVerificationRateLimitException(config.minRequestIntervalSeconds)
            }
            if (challenges.countByEventIdAndCreatedAtAfter(link.eventId, now.minusMinutes(1)) >= MAX_EVENT_REQUESTS_PER_MINUTE) {
                throw EventGuestVerificationRateLimitException(60)
            }
            val id = UUID.randomUUID().toString()
            challenges.invalidateCodes(link.eventId, link.linkHash, phoneHash)
            challenges.save(EventGuestPhoneChallenge(
                id, link.eventId, link.linkHash, phoneHash, protectedHash("event-guest-code", "$id:$code"),
                now, now.plusSeconds(config.codeTtlSeconds)
            ))
        })
        sender.sendVerificationCode(phone, code)
        val remaining = Duration.between(now(), challenge.expiresAt).seconds.coerceAtLeast(0)
        return PhoneVerificationService.ChallengeStarted(challenge.id, remaining, config.minRequestIntervalSeconds)
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = [InvalidPhoneVerificationCodeException::class])
    fun confirm(linkToken: String, challengeId: String, code: String): VerifiedPhone {
        val (link, event) = resolveLink(linkToken, lock = true)
        val now = now()
        requireOpen(event, now)
        val challenge = challenges.findById(challengeId)
            .filter { it.eventId == link.eventId && it.linkHash == link.linkHash }
            .orElseThrow { InvalidPhoneVerificationCodeException() }
        val expected = challenge.codeHash
        if (expected == null || !now.isBefore(challenge.expiresAt)
            || challenge.failedAttempts >= authProperties.phoneVerification.maxAttempts) {
            throw InvalidPhoneVerificationCodeException()
        }
        val submitted = protectedHash("event-guest-code", "$challengeId:$code")
        if (!MessageDigest.isEqual(expected.toByteArray(), submitted.toByteArray())) {
            challenge.failedAttempts++
            throw InvalidPhoneVerificationCodeException()
        }
        val proof = token()
        challenge.codeHash = null
        challenge.proofHash = digest(proof)
        challenge.proofExpiresAt = minOf(now.plusMinutes(15), event.startsAt, link.expiresAt)
        return VerifiedPhone(proof, challenge.proofExpiresAt!!)
    }

    // Requests remain available for the rolling rate limit before cleanup.
    @Transactional
    fun removeOldChallenges() {
        val cutoff = now().minusDays(1)
        challenges.deleteInactivePhoneLocks(cutoff)
        challenges.deleteOlderThan(cutoff)
    }

    private fun requireManager(accountId: Long, event: Event) {
        val account = accounts.findById(accountId).orElseThrow { ResourceNotFoundException("Account not found") }
        if (!eventService.canEditEvent(account, event)) throw ForbiddenException("Event management permission required")
    }

    private fun resolveLink(token: String, lock: Boolean = false): Pair<EventGuestAccess, Event> {
        requireEnabled()
        if (!TOKEN_PATTERN.matches(token)) throw unavailableLink()
        val hash = digest(token)
        // Read only the ID before locking so link rotation is observed on the following lookup.
        val id = access.findEventIdForLink(hash) ?: throw unavailableLink()
        val event = (if (lock) events.findByIdForUpdate(id) else events.findById(id)).orElseThrow(::unavailableLink)
        val link = activeAccess(id, now())?.takeIf { it.linkHash == hash } ?: throw unavailableLink()
        return link to event
    }

    private fun activeAccess(eventId: Long, now: LocalDateTime): EventGuestAccess? =
        access.findById(eventId).filter { now.isBefore(it.expiresAt) }.orElse(null)

    private fun lockEvent(eventId: Long): Event =
        events.findByIdForUpdate(eventId).orElseThrow { ResourceNotFoundException("Event not found") }

    private fun canIssue(event: Event, now: LocalDateTime): Boolean =
        isEligible(event) && event.status in setOf(EventStatus.DRAFT, EventStatus.OPEN) && now.isBefore(event.startsAt)

    private fun isEligible(event: Event): Boolean =
        event.parentEvent == null && !event.groupizeEnabled && !event.isPaymentRequired() && !event.isKusbfAssociated() &&
            event.visibilityType in setOf(VisibilityType.PUBLIC, VisibilityType.LINK_ONLY) &&
            event.joinPolicy in setOf(JoinPolicy.INSTANT, JoinPolicy.APPROVAL_REQUIRED)

    private fun requireOpen(event: Event, now: LocalDateTime) {
        check(canIssue(event, now) && event.status == EventStatus.OPEN && event.applicationStartsAt?.isAfter(now) != true) {
            "Guest verification is not open for this event"
        }
    }

    private fun requireEnabled() {
        if (!enabled) throw unavailableLink()
    }

    private fun unavailableLink() = ResourceNotFoundException("Event guest link is not available")

    private fun now(): LocalDateTime = LocalDateTime.now(clock)

    private fun token(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

    private fun digest(value: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    private fun protectedHash(context: String, value: String): String {
        val key = "${authProperties.jwt.secret}:${authProperties.phoneVerification.codePepper}".toByteArray()
        val hmac = Mac.getInstance("HmacSHA256")
        hmac.init(SecretKeySpec(key, "HmacSHA256"))
        return HexFormat.of().formatHex(hmac.doFinal("$context:$value".toByteArray()))
    }

    data class Settings(val available: Boolean, val canIssue: Boolean, val linkActive: Boolean, val expiresAt: LocalDateTime?)
    data class IssuedLink(val linkToken: String, val expiresAt: LocalDateTime)
    data class Preview(
        val title: String,
        val startsAt: LocalDateTime,
        val applicationStartsAt: LocalDateTime?,
        val locationName: String?,
        val registration: Registration
    )
    data class VerifiedPhone(val proofToken: String, val expiresAt: LocalDateTime)
    enum class Registration { UPCOMING, OPEN, CLOSED }

    private companion object {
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
