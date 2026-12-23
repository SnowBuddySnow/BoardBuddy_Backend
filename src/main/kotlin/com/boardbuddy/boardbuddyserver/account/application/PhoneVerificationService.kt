package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.PhoneVerificationChallenge
import com.boardbuddy.boardbuddyserver.account.domain.PhoneVerificationPurpose
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AppleSignInStore
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import java.time.LocalDateTime
import java.util.Collections
import java.util.HexFormat
import java.util.UUID

@Service
class PhoneVerificationService(
    private val accountRepository: AccountRepository,
    private val accountProfileRepository: AccountProfileRepository,
    private val socialIdentityRepository: SocialIdentityRepository,
    private val phoneIdentityRepository: VerifiedPhoneIdentityRepository,
    private val challengeRepository: PhoneVerificationChallengeRepository,
    private val schoolEmailChallengeRepository: SchoolEmailVerificationChallengeRepository,
    private val sender: PhoneVerificationSender,
    private val authProperties: FoundationAuthProperties,
    private val refreshTokenService: com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService,
    private val jwtService: FoundationJwtService,
    private val signupPolicyService: SignupPolicyService,
    private val clock: java.time.Clock,
    private val appleSignInStore: AppleSignInStore
) {

    private val secureRandom = SecureRandom()

    @Transactional
    fun start(accountId: Long, phoneNumber: String): ChallengeStarted {
        accountRepository.findById(accountId)
            .orElseThrow { IllegalArgumentException("Account not found: $accountId") }
        val normalized = normalizeKoreanMobile(phoneNumber)
        phoneIdentityRepository.findByAccountId(accountId).ifPresent { identity ->
            if (identity.normalizedPhoneNumber != normalized) {
                throw IllegalStateException("Phone number changes require a separate recovery flow")
            }
        }
        requireNewPhoneAllowed(normalized)
        enforceRequestLimits(accountId, normalized)

        val id = UUID.randomUUID().toString()
        val code = generateCode(secureRandom)
        val ttl = authProperties.phoneVerification.codeTtlSeconds
        val challenge = PhoneVerificationChallenge(
            id = id,
            requestedAccountId = accountId,
            normalizedPhoneNumber = normalized,
            codeHash = hash(id, code),
            createdAt = LocalDateTime.now(clock),
            expiresAt = LocalDateTime.now(clock).plusSeconds(ttl)
        )
        challengeRepository.save(challenge)
        sender.sendVerificationCode(normalized, code)
        return ChallengeStarted(
            id,
            ttl,
            authProperties.phoneVerification.minRequestIntervalSeconds
        )
    }

    @Transactional(noRollbackFor = [InvalidPhoneVerificationCodeException::class])
    fun confirm(accountId: Long, challengeId: String, code: String?): PhoneVerificationResult {
        val challenge = challengeRepository.lockById(challengeId)
            .orElseThrow { IllegalArgumentException("인증 요청을 찾을 수 없어요. 인증번호를 다시 받아 주세요.") }
        if (challenge.requestedAccountId != accountId || challenge.purpose != PhoneVerificationPurpose.ACCOUNT_SIGNUP) {
            throw IllegalStateException("인증 요청을 확인할 수 없어요. 인증번호를 다시 받아 주세요.")
        }
        val now = LocalDateTime.now(clock)
        if (challenge.consumedAt != null || challenge.verifiedAt != null) {
            throw IllegalStateException("이미 사용한 인증번호예요. 인증번호를 다시 받아 주세요.")
        }
        if (challenge.expiresAt.isBefore(now)) {
            throw IllegalStateException("인증번호 입력 시간이 지났어요. 인증번호를 다시 받아 주세요.")
        }
        if (challenge.failedAttempts >= authProperties.phoneVerification.maxAttempts) {
            throw IllegalStateException("인증번호를 여러 번 잘못 입력했어요. 인증번호를 다시 받아 주세요.")
        }
        if (code == null || !MessageDigest.isEqual(
                challenge.codeHash.toByteArray(StandardCharsets.US_ASCII),
                hash(challengeId, code.trim()).toByteArray(StandardCharsets.US_ASCII)
            )
        ) {
            challenge.recordFailedAttempt()
            throw InvalidPhoneVerificationCodeException()
        }

        requireNewPhoneAllowed(challenge.normalizedPhoneNumber)
        challenge.markVerified(now)
        val requested = accountRepository.findById(accountId)
            .orElseThrow { IllegalArgumentException("Account not found: $accountId") }
        val existing = phoneIdentityRepository
            .findByNormalizedPhoneNumber(challenge.normalizedPhoneNumber).orElse(null)

        val resolved: Account
        val resolution: PhoneVerificationResolution
        if (existing == null || existing.account.id == accountId) {
            if (existing == null) {
                phoneIdentityRepository.save(
                    VerifiedPhoneIdentity(
                        account = requested,
                        normalizedPhoneNumber = challenge.normalizedPhoneNumber,
                        verifiedAt = now
                    )
                )
            }
            resolved = requested
            resolution = PhoneVerificationResolution.VERIFIED
        } else {
            resolved = consolidatePendingAccount(requested, existing.account)
            resolution = PhoneVerificationResolution.LINKED_EXISTING_ACCOUNT
        }
        challenge.markConsumed(now)
        val linkedProviders = socialIdentityRepository.findAllByAccountId(resolved.id!!)
            .map { it.provider }
            .distinct()
            .sortedBy { it.ordinal }
        return PhoneVerificationResult(
            resolution,
            resolved.id,
            resolved.status,
            resolved.userType,
            jwtService.generateAccessToken(resolved.id),
            refreshTokenService.issue(resolved.id!!),
            linkedProviders
        )
    }

    @Transactional
    fun startGuestVerification(
        phoneNumber: String,
        guestInvitationId: String? = null,
        requestedAccountId: Long? = null
    ): ChallengeStarted {
        val prepared = prepareGuestVerification(phoneNumber, guestInvitationId, requestedAccountId)
        sender.sendVerificationCode(prepared.phoneNumber, prepared.code)
        return prepared.challenge
    }

    /** Reserve quota before the caller contacts SMS; never expose this value through an API. */
    @Transactional
    fun prepareGuestVerification(
        phoneNumber: String,
        guestInvitationId: String?,
        requestedAccountId: Long? = null
    ): PreparedGuestChallenge {
        val normalized = normalizeKoreanMobile(phoneNumber)
        signupPolicyService.requirePhoneAllowed(normalized)
        // A member registering guests spends their own SMS budget, so one account cannot fan out
        // across many numbers; anonymous invitation challenges are bounded by the invitation.
        if (requestedAccountId != null) enforceRequestLimits(requestedAccountId, normalized)
        else enforceGuestPhoneRequestLimits(normalized)

        val id = UUID.randomUUID().toString()
        val code = generateCode(secureRandom)
        val ttl = authProperties.phoneVerification.codeTtlSeconds
        val challenge = PhoneVerificationChallenge(
            id = id,
            purpose = PhoneVerificationPurpose.GUEST_SEASON_BOOKING,
            requestedAccountId = requestedAccountId,
            guestInvitationId = guestInvitationId,
            normalizedPhoneNumber = normalized,
            codeHash = hash(id, code),
            createdAt = LocalDateTime.now(clock),
            expiresAt = LocalDateTime.now(clock).plusSeconds(ttl)
        )
        challengeRepository.save(challenge)
        return PreparedGuestChallenge(normalized, code, ChallengeStarted(
            id, ttl, authProperties.phoneVerification.minRequestIntervalSeconds
        ))
    }

    data class PreparedGuestChallenge(val phoneNumber: String, val code: String, val challenge: ChallengeStarted)

    @Transactional(noRollbackFor = [InvalidPhoneVerificationCodeException::class])
    fun confirmGuestVerification(challengeId: String, code: String?, requestedAccountId: Long? = null): GuestPhoneVerified {
        val challenge = challengeRepository.lockById(challengeId)
            .orElseThrow { IllegalArgumentException("인증 요청을 찾을 수 없어요. 인증번호를 다시 받아 주세요.") }
        if (requestedAccountId != null && challenge.requestedAccountId != requestedAccountId) {
            throw IllegalArgumentException("인증 요청을 찾을 수 없어요. 인증번호를 다시 받아 주세요.")
        }
        signupPolicyService.requirePhoneAllowed(challenge.normalizedPhoneNumber)
        require(challenge.purpose == PhoneVerificationPurpose.GUEST_SEASON_BOOKING) {
            "게스트 예약용 인증번호를 다시 받아 주세요."
        }
        val now = LocalDateTime.now(clock)
        if (challenge.consumedAt != null || challenge.verifiedAt != null) {
            throw IllegalStateException("이미 사용한 인증번호예요. 인증번호를 다시 받아 주세요.")
        }
        if (challenge.expiresAt.isBefore(now)) {
            throw IllegalStateException("인증번호 입력 시간이 지났어요. 인증번호를 다시 받아 주세요.")
        }
        if (challenge.failedAttempts >= authProperties.phoneVerification.maxAttempts) {
            throw IllegalStateException("인증번호를 여러 번 잘못 입력했어요. 인증번호를 다시 받아 주세요.")
        }
        if (code == null || !MessageDigest.isEqual(
                challenge.codeHash.toByteArray(StandardCharsets.US_ASCII),
                hash(challengeId, code.trim()).toByteArray(StandardCharsets.US_ASCII)
            )
        ) {
            challenge.recordFailedAttempt()
            throw InvalidPhoneVerificationCodeException()
        }
        challenge.markVerified(now)
        challenge.markConsumed(now)
        return GuestPhoneVerified(
            challengeId = challenge.id,
            normalizedPhoneNumber = challenge.normalizedPhoneNumber,
            verifiedAt = now,
            guestInvitationId = challenge.guestInvitationId
        )
    }

    private fun enforceGuestPhoneRequestLimits(normalizedPhoneNumber: String) {
        val properties = authProperties.phoneVerification
        val now = LocalDateTime.now(clock)
        val dailyLimit = properties.maxRequestsPerDay
        if (challengeRepository.countByNormalizedPhoneNumberAndCreatedAtAfter(normalizedPhoneNumber, now.minusDays(1)) >= dailyLimit) {
            throw IllegalStateException("인증번호는 하루 ${dailyLimit}번까지 받을 수 있어요. 내일 다시 시도해 주세요.")
        }
        val intervalSeconds = properties.minRequestIntervalSeconds
        if (intervalSeconds > 0 &&
            challengeRepository.countByNormalizedPhoneNumberAndCreatedAtAfter(normalizedPhoneNumber, now.minusSeconds(intervalSeconds.toLong())) > 0
        ) {
            throw IllegalStateException("인증번호를 다시 받으려면 ${intervalSeconds}초 후에 시도해 주세요.")
        }
    }

    private fun consolidatePendingAccount(source: Account, target: Account): Account {
        if (source.status != AccountStatus.PENDING_PROFILE || accountProfileRepository.existsById(source.id!!)) {
            throw IllegalStateException("Active accounts require a reviewed account merge")
        }
        if (target.status != AccountStatus.ACTIVE && target.status != AccountStatus.PENDING_PROFILE) {
            throw IllegalStateException("Suspended or deleted accounts require account recovery")
        }
        if (target.status == AccountStatus.PENDING_PROFILE && accountProfileRepository.existsById(target.id!!)) {
            throw IllegalStateException("Inconsistent pending account requires review")
        }
        val sourceId = source.id!!
        val targetId = target.id!!
        val sourceIdentities = socialIdentityRepository.findAllByAccountId(sourceId)
        for (identity in sourceIdentities) {
            if (socialIdentityRepository.existsByAccountIdAndProvider(targetId, identity.provider)) {
                throw IllegalStateException("Existing account already has this login provider")
            }
            identity.reassignTo(target)
        }
        socialIdentityRepository.saveAll(sourceIdentities)
        socialIdentityRepository.flush()
        schoolEmailChallengeRepository.deleteAllByAccountId(sourceId)
        schoolEmailChallengeRepository.flush()
        // Deleting the source cascades to its Apple tokens; keep them for the target's account deletion.
        appleSignInStore.moveTokens(sourceId, targetId)
        refreshTokenService.deleteAllForAccount(sourceId)
        accountRepository.delete(source)
        accountRepository.flush()
        return target
    }

    private fun enforceRequestLimits(accountId: Long, normalizedPhoneNumber: String) {
        val properties = authProperties.phoneVerification
        val now = LocalDateTime.now(clock)

        val dailyLimit = properties.maxRequestsPerDay
        val oneDayAgo = now.minusDays(1)
        if (challengeRepository.countByRequestedAccountIdAndCreatedAtAfter(accountId, oneDayAgo) >= dailyLimit ||
            challengeRepository.countByNormalizedPhoneNumberAndCreatedAtAfter(normalizedPhoneNumber, oneDayAgo) >= dailyLimit
        ) {
            throw IllegalStateException("인증번호는 하루 ${dailyLimit}번까지 받을 수 있어요. 내일 다시 시도해 주세요.")
        }

        val intervalSeconds = properties.minRequestIntervalSeconds
        if (intervalSeconds > 0) {
            val intervalStart = now.minusSeconds(intervalSeconds.toLong())
            if (challengeRepository.countByRequestedAccountIdAndCreatedAtAfter(accountId, intervalStart) > 0 ||
                challengeRepository.countByNormalizedPhoneNumberAndCreatedAtAfter(normalizedPhoneNumber, intervalStart) > 0
            ) {
                throw IllegalStateException("인증번호를 다시 받으려면 ${intervalSeconds}초 후에 시도해 주세요.")
            }
        }
    }

    private fun hash(challengeId: String, code: String): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val input = "$challengeId:$code:${authProperties.phoneVerification.codePepper}"
            HexFormat.of().formatHex(digest.digest(input.toByteArray(StandardCharsets.UTF_8)))
        } catch (ex: NoSuchAlgorithmException) {
            throw IllegalStateException("SHA-256 is unavailable", ex)
        }
    }

    data class ChallengeStarted(
        val challengeId: String,
        val expiresInSeconds: Long,
        val retryAfterSeconds: Int
    )

    data class GuestPhoneVerified(
        val challengeId: String,
        val normalizedPhoneNumber: String,
        val verifiedAt: LocalDateTime,
        val guestInvitationId: String?
    )

    private fun requireNewPhoneAllowed(normalized: String) {
        // Keep linking an existing active account available when new 070 admissions are closed.
        if (!normalized.startsWith("+8270")) return
        val existing = phoneIdentityRepository.findByNormalizedPhoneNumber(normalized).orElse(null)
        if (existing?.account?.status != AccountStatus.ACTIVE) signupPolicyService.requirePhoneAllowed(normalized)
    }

    companion object {
        @JvmStatic
        fun normalizeKoreanMobile(value: String?): String {
            var digits = if (value == null) "" else value.replace(Regex("\\D"), "")
            if (digits.startsWith("82")) digits = "0" + digits.substring(2)
            if (!digits.matches(Regex("0[17]0\\d{8}"))) {
                throw IllegalArgumentException("A valid Korean 010 or 070 phone number is required")
            }
            return "+82" + digits.substring(1)
        }

        /** Generates a six-digit OTP containing exactly four distinct digits. */
        @JvmStatic
        fun generateCode(random: SecureRandom): String {
            val digits = mutableListOf<Char>()
            for (digit in '0'..'9') digits.add(digit)
            digits.shuffle(random)

            val code = mutableListOf<Char>()
            val pool = digits.subList(0, 4)
            code.addAll(pool)
            code.add(pool[random.nextInt(pool.size)])
            code.add(pool[random.nextInt(pool.size)])
            code.shuffle(random)

            val result = StringBuilder(6)
            code.forEach { result.append(it) }
            return result.toString()
        }
    }
}
