package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailDomain
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailVerificationChallenge
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailDomainRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationUnavailableException
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.net.IDN
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.SecureRandom
import java.time.Duration
import java.time.LocalDateTime
import java.util.Base64
import java.util.HexFormat
import java.util.Locale
import java.util.Optional
import java.util.UUID

@Service
class SchoolEmailVerificationService(
    private val accountRepository: AccountRepository,
    private val profileRepository: AccountProfileRepository,
    private val schoolRepository: com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository,
    private val emailDomainRepository: SchoolEmailDomainRepository,
    private val challengeRepository: SchoolEmailVerificationChallengeRepository,
    private val sender: SchoolEmailVerificationSender,
    private val authProperties: FoundationAuthProperties,
    private val events: ApplicationEventPublisher
) {

    private val secureRandom = SecureRandom()

    @Transactional
    fun startSignup(accountId: Long, schoolId: Long, email: String): ChallengeStarted {
        val account = requirePendingAccount(accountId, lock = true)
        if (!sender.isConfigured()) throw SchoolEmailVerificationUnavailableException("School email delivery is unavailable")
        val school = schoolRepository.findByIdAndActiveTrue(schoolId).orElseThrow { IllegalArgumentException("학교를 다시 선택해 주세요.") }
        val domains = enabledDomains(school)
        require(domains.isNotEmpty()) { "이 학교는 아직 이메일 인증을 지원하지 않습니다." }
        return createChallenge(account, school, normalizeAndValidateEmail(email, domains))
    }

    @Transactional(noRollbackFor = [InvalidSchoolEmailVerificationCodeException::class])
    fun confirmSignup(accountId: Long, challengeId: String, code: String?): SignupProofStatus {
        requirePendingAccount(accountId, lock = true)
        val challenge = challengeRepository.lockById(challengeId).orElseThrow { IllegalArgumentException("인증 요청을 찾을 수 없습니다.") }
        require(challenge.account.id == accountId) { "다른 계정의 인증 요청입니다." }
        validateUsable(challenge)
        require(challenge.failedAttempts < authProperties.schoolEmailVerification.maxAttempts) { "인증 시도 횟수를 초과했습니다." }
        val supplied = hash("code:$challengeId:${normalizeCode(code)}")
        if (!constantTimeEquals(challenge.codeHash, supplied)) {
            challenge.recordFailedAttempt()
            throw InvalidSchoolEmailVerificationCodeException()
        }
        challenge.verifiedAt = LocalDateTime.now()
        return signupProofStatus(accountId, challengeId)
    }

    @Transactional(readOnly = true)
    fun signupProofStatus(accountId: Long, challengeId: String): SignupProofStatus {
        requirePendingAccount(accountId)
        val challenge = challengeRepository.findById(challengeId).orElseThrow { IllegalArgumentException("인증 요청을 찾을 수 없습니다.") }
        require(challenge.account.id == accountId) { "다른 계정의 인증 요청입니다." }
        return SignupProofStatus(challenge.id, challenge.verifiedAt != null && challenge.consumedAt == null && challenge.expiresAt.isAfter(LocalDateTime.now()), maskEmail(challenge.email))
    }

    private fun requirePendingAccount(accountId: Long, lock: Boolean = false): Account {
        val account = (if (lock) accountRepository.findForCrewJoin(accountId) else accountRepository.findById(accountId)).orElseThrow { IllegalArgumentException("계정을 찾을 수 없습니다.") }
        check(account.status == com.boardbuddy.boardbuddyserver.account.domain.AccountStatus.PENDING_PROFILE && !profileRepository.existsById(accountId)) { "가입 진행 중인 계정에서만 사용할 수 있습니다." }
        return account
    }

    data class SignupProofStatus(val challengeId: String, val verified: Boolean, val maskedEmail: String)

    /**
     * Starts verification only when both the selected school and the delivery transport are configured.
     * Profile completion must remain successful when optional school-email delivery is unavailable.
     */
    @Transactional
    fun startIfConfigured(accountId: Long): Optional<ChallengeStarted> {
        val claim = requireStudentClaim(accountId)
        val domains = enabledDomains(claim.school)
        if (domains.isEmpty() ||
            !sender.isConfigured() ||
            claim.account.universityVerificationStatus == UniversityVerificationStatus.VERIFIED
        ) {
            return Optional.empty()
        }
        return try {
            Optional.of(start(claim, domains))
        } catch (_: SchoolEmailVerificationUnavailableException) {
            Optional.empty()
        }
    }

    @Transactional
    fun start(accountId: Long): ChallengeStarted {
        return start(accountId, null)
    }

    @Transactional
    fun start(accountId: Long, emailOverride: String?): ChallengeStarted {
        if (!sender.isConfigured()) {
            throw SchoolEmailVerificationUnavailableException(
                "School email verification sender is not configured"
            )
        }
        var claim = requireStudentClaim(accountId)
        val domains = enabledDomains(claim.school)
        if (domains.isEmpty()) {
            throw IllegalStateException("Student email verification is not configured for this school")
        }
        if (!emailOverride.isNullOrBlank()) {
            val normalizedEmail = normalizeAndValidateEmail(emailOverride, domains)
            claim.profile.updateEmail(normalizedEmail)
            claim.account.clearUniversityVerification()
            claim = VerificationClaim(claim.account, claim.profile, claim.school, normalizedEmail)
        } else if (claim.account.universityVerificationStatus == UniversityVerificationStatus.VERIFIED) {
            throw IllegalStateException("Student account is already verified for this school")
        }
        return start(claim, domains)
    }

    @Transactional(noRollbackFor = [InvalidSchoolEmailVerificationCodeException::class])
    fun confirmCode(accountId: Long, challengeId: String, code: String?): VerificationResult {
        val challenge = challengeRepository.findById(challengeId)
            .orElseThrow { IllegalArgumentException("School email verification challenge not found") }
        if (challenge.account.id != accountId) {
            throw IllegalStateException("School email verification challenge belongs to another account")
        }
        validateUsable(challenge)
        val maxAttempts = authProperties.schoolEmailVerification.maxAttempts
        if (challenge.failedAttempts >= maxAttempts) {
            throw IllegalStateException("School email verification attempts exceeded")
        }
        val suppliedHash = hash("code:$challengeId:${normalizeCode(code)}")
        if (!constantTimeEquals(challenge.codeHash, suppliedHash)) {
            challenge.recordFailedAttempt()
            throw InvalidSchoolEmailVerificationCodeException()
        }
        return complete(challenge)
    }

    @Transactional
    fun activate(token: String?): VerificationResult {
        val normalizedToken = token?.trim() ?: ""
        if (normalizedToken.isEmpty()) {
            throw IllegalArgumentException("Activation token is required")
        }
        val challenge = challengeRepository
            .findByTokenHash(hash("link:$normalizedToken"))
            .orElseThrow { IllegalArgumentException("School email activation link is invalid") }
        validateUsable(challenge)
        return complete(challenge)
    }

    @Transactional(readOnly = true)
    fun status(accountId: Long): VerificationStatus {
        val claim = requireStudentClaim(accountId)
        val latest = challengeRepository
            .findFirstByAccountIdOrderByCreatedAtDesc(accountId).orElse(null)
        val configured = enabledDomains(claim.school).isNotEmpty()
        val currentChallenge = latest != null &&
            latest.school.id == claim.school.id &&
            latest.email.equals(claim.email, ignoreCase = true)
        return VerificationStatus(
            status = claim.account.universityVerificationStatus,
            configured = configured,
            deliveryAvailable = sender.isConfigured(),
            schoolName = claim.school.name,
            maskedEmail = maskEmail(claim.email),
            challengeId = if (currentChallenge) latest?.id else null,
            expiresAt = if (currentChallenge) latest?.expiresAt else null,
            retryAfterSeconds = if (currentChallenge && latest?.createdAt != null) {
                maxOf(0, (java.time.Duration.between(LocalDateTime.now(), latest.createdAt!!
                    .plusSeconds(authProperties.schoolEmailVerification.minRequestIntervalSeconds.toLong())).toMillis() + 999) / 1000)
            } else 0
        )
    }

    private fun start(claim: VerificationClaim, domains: List<SchoolEmailDomain>): ChallengeStarted {
        val email = normalizeAndValidateEmail(claim.email, domains)
        val result = createChallenge(claim.account, claim.school, email)
        claim.account.markUniversityVerificationPending()
        return result
    }

    private fun createChallenge(account: Account, school: School, email: String): ChallengeStarted {
        enforceRequestLimits(account.id!!)

        val challengeId = UUID.randomUUID().toString()
        val code = "%06d".format(secureRandom.nextInt(1_000_000))
        val tokenBytes = ByteArray(32)
        secureRandom.nextBytes(tokenBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes)
        val ttl = authProperties.schoolEmailVerification.proofTtlSeconds
        val expiresAt = LocalDateTime.now().plusSeconds(ttl)

        val challenge = SchoolEmailVerificationChallenge(
            id = challengeId,
            account = account,
            school = school,
            email = email,
            codeHash = hash("code:$challengeId:$code"),
            tokenHash = hash("link:$token"),
            expiresAt = expiresAt
        )
        val activationLink = activationLink(token)
        sender.send(email, school.name, code, activationLink, ttl)
        challengeRepository.save(challenge)
        return ChallengeStarted(
            challengeId = challengeId,
            maskedEmail = maskEmail(email),
            expiresInSeconds = ttl,
            retryAfterSeconds = authProperties.schoolEmailVerification.minRequestIntervalSeconds,
            expiresAt = expiresAt
        )
    }

    private fun complete(challenge: SchoolEmailVerificationChallenge): VerificationResult {
        // Serialize verification admission with PIN joins and manual approvals.
        val account = accountRepository.findForCrewJoin(challenge.account.id!!)
            .orElseThrow { IllegalStateException("Account not found") }
        if (account.status == com.boardbuddy.boardbuddyserver.account.domain.AccountStatus.PENDING_PROFILE && !profileRepository.existsById(account.id!!)) {
            check(challenge.school.active) { "학교 인증을 진행할 수 없습니다." }
            val now = LocalDateTime.now()
            challenge.verifiedAt = now
            return VerificationResult(account.id, challenge.school.name, maskEmail(challenge.email), UniversityVerificationStatus.VERIFIED, now, true)
        }
        val currentProfile = profileRepository.findByAccount(account)
            .orElseThrow { IllegalStateException("Account profile not found") }
        if (account.userType != AccountType.KUSBF ||
            currentProfile.school == null ||
            currentProfile.school!!.id != challenge.school.id ||
            currentProfile.email == null ||
            !currentProfile.email!!.trim().equals(challenge.email, ignoreCase = true)
        ) {
            throw IllegalStateException("The student school or email changed after this verification was requested")
        }
        val now = LocalDateTime.now()
        challenge.markVerified(now)
        account.markUniversityVerified()
        events.publishEvent(SchoolEmailVerified(account.id!!))
        return VerificationResult(
            accountId = challenge.account.id,
            schoolName = challenge.school.name,
            maskedEmail = maskEmail(challenge.email),
            status = UniversityVerificationStatus.VERIFIED,
            verifiedAt = now
        )
    }

    private fun requireStudentClaim(accountId: Long): VerificationClaim {
        val account = accountRepository.findById(accountId)
            .orElseThrow { IllegalArgumentException("Account not found: $accountId") }
        if (account.userType != AccountType.KUSBF) {
            throw IllegalStateException("Only student accounts can request school email verification")
        }
        val profile = profileRepository.findByAccount(account)
            .orElseThrow { IllegalStateException("Account profile not found") }
        if (profile.school == null) {
            throw IllegalStateException("Student profile does not have a school")
        }
        return VerificationClaim(account, profile, profile.school!!, profile.email)
    }

    private fun enabledDomains(school: School): List<SchoolEmailDomain> {
        return emailDomainRepository.findAllBySchoolAndVerificationEnabledTrueOrderByDomainAsc(school)
    }

    private fun normalizeAndValidateEmail(rawEmail: String?, domains: List<SchoolEmailDomain>): String {
        if (rawEmail.isNullOrBlank()) {
            throw IllegalArgumentException("A school email address is required for student verification")
        }
        val email = rawEmail.trim().lowercase(Locale.ROOT)
        val at = email.lastIndexOf('@')
        if (at <= 0 || at == email.length - 1) {
            throw IllegalArgumentException("A valid school email address is required")
        }
        val domain: String = try {
            IDN.toASCII(email.substring(at + 1))
        } catch (ex: IllegalArgumentException) {
            throw IllegalArgumentException("A valid school email address is required")
        }
        val allowed = domains.map { it.domain.lowercase(Locale.ROOT) }
            .any { value -> domain == value }
        if (!allowed) {
            throw IllegalArgumentException("Email address does not match the selected school's domain")
        }
        return email
    }

    private fun validateUsable(challenge: SchoolEmailVerificationChallenge) {
        if (challenge.consumedAt != null || challenge.verifiedAt != null) {
            throw IllegalStateException("School email verification challenge has already been used")
        }
        if (challenge.expiresAt.isBefore(LocalDateTime.now())) {
            throw IllegalStateException("School email verification challenge has expired")
        }
    }

    private fun enforceRequestLimits(accountId: Long) {
        val settings = authProperties.schoolEmailVerification
        val now = LocalDateTime.now()
        val daily = challengeRepository.countByAccountIdAndCreatedAtAfter(accountId, now.minusDays(1))
        if (daily >= settings.maxRequestsPerDay) {
            throw IllegalStateException(
                "School email verification is limited to ${settings.maxRequestsPerDay} requests per day"
            )
        }
        challengeRepository.findFirstByAccountIdOrderByCreatedAtDesc(accountId).ifPresent { latest ->
            val retryAt = latest.createdAt!!.plusSeconds(settings.minRequestIntervalSeconds.toLong())
            if (retryAt.isAfter(now)) {
                val wait = Math.max(1, Duration.between(now, retryAt).toSeconds())
                throw IllegalStateException("Wait $wait seconds before requesting another verification email")
            }
        }
    }

    private fun activationLink(token: String): String {
        var base = authProperties.schoolEmailVerification.frontendBaseUrl
        base = if (base.isBlank()) "http://localhost:5173" else base.trim()
        while (base.endsWith("/")) base = base.substring(0, base.length - 1)
        return "$base/?view=student_verification&token=$token"
    }

    private fun normalizeCode(code: String?): String {
        return code?.trim() ?: ""
    }

    private fun hash(value: String): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val pepper = authProperties.schoolEmailVerification.proofPepper
            digest.update(pepper.toByteArray(StandardCharsets.UTF_8))
            digest.update(':'.code.toByte())
            HexFormat.of().formatHex(digest.digest(value.toByteArray(StandardCharsets.UTF_8)))
        } catch (ex: NoSuchAlgorithmException) {
            throw IllegalStateException("SHA-256 is unavailable", ex)
        }
    }

    private fun constantTimeEquals(expected: String, actual: String): Boolean {
        return MessageDigest.isEqual(
            expected.toByteArray(StandardCharsets.US_ASCII),
            actual.toByteArray(StandardCharsets.US_ASCII)
        )
    }

    private fun maskEmail(email: String?): String {
        if (email == null || !email.contains("@")) return ""
        val at = email.indexOf('@')
        val local = email.substring(0, at)
        val visible = local.substring(0, Math.min(2, local.length))
        return visible + "***" + email.substring(at)
    }

    private data class VerificationClaim(
        val account: Account,
        val profile: AccountProfile,
        val school: School,
        val email: String?
    )

    data class ChallengeStarted(
        val challengeId: String,
        val maskedEmail: String,
        val expiresInSeconds: Long,
        val retryAfterSeconds: Int,
        val expiresAt: LocalDateTime
    )

    data class VerificationResult(
        val accountId: Long?,
        val schoolName: String,
        val maskedEmail: String,
        val status: UniversityVerificationStatus,
        val verifiedAt: LocalDateTime,
        val signupPending: Boolean = false
    )

    data class VerificationStatus(
        val status: UniversityVerificationStatus,
        val configured: Boolean,
        val deliveryAvailable: Boolean,
        val schoolName: String,
        val maskedEmail: String,
        val challengeId: String?,
        val expiresAt: LocalDateTime?,
        val retryAfterSeconds: Long = 0
    )
}
