package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.time.LocalDateTime
import java.util.UUID

/**
 * Creates disposable accounts for repeating the production signup API flow.
 *
 * Real OAuth and SMS verification remain tied to the authenticated developer.
 * The disposable account receives a reserved synthetic phone identity so that
 * profile completion can use the normal endpoint without moving the developer's
 * unique verified phone identity to another account.
 */
@Service
class SignupAuditService(
    private val accountRepository: AccountRepository,
    private val accountProfileRepository: AccountProfileRepository,
    private val socialIdentityRepository: SocialIdentityRepository,
    private val verifiedPhoneIdentityRepository: VerifiedPhoneIdentityRepository,
    private val refreshTokenService: com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService,
    private val jwtService: FoundationJwtService,
    private val developerAccess: SchoolManagementDeveloperAccess
) {

    private val secureRandom = SecureRandom()

    @Transactional
    fun create(developerAccountId: Long): SignupAuditAccount {
        requireDeveloper(developerAccountId)

        val account = accountRepository.save(Account())
        socialIdentityRepository.save(
            SocialIdentity(
                account = account,
                provider = SocialLoginProvider.KAKAO,
                providerUserId = "$AUDIT_IDENTITY_PREFIX${UUID.randomUUID()}"
            )
        )

        val phoneNumber = allocateSyntheticPhoneNumber()
        verifiedPhoneIdentityRepository.save(
            VerifiedPhoneIdentity(
                account = account,
                normalizedPhoneNumber = PhoneVerificationService.normalizeKoreanMobile(phoneNumber),
                verifiedAt = LocalDateTime.now()
            )
        )

        return SignupAuditAccount(
            accountId = account.id!!,
            accountCode = account.publicCode ?: "",
            phoneNumber = phoneNumber,
            accessToken = jwtService.generateAccessToken(account.id),
            refreshToken = refreshTokenService.issue(account.id!!)
        )
    }

    @Transactional
    fun delete(developerAccountId: Long, auditAccountId: Long) {
        requireDeveloper(developerAccountId)
        if (developerAccountId == auditAccountId) {
            throw IllegalArgumentException("The developer account cannot be deleted as a signup audit")
        }

        val account = accountRepository.findById(auditAccountId)
            .orElseThrow { ResourceNotFoundException("Signup audit account not found") }
        val identities = socialIdentityRepository.findAllByAccountId(auditAccountId)
        if (identities.isEmpty() || identities.any { !it.providerUserId.startsWith(AUDIT_IDENTITY_PREFIX) }) {
            throw ForbiddenException("Only disposable signup audit accounts can be deleted")
        }

        if (accountProfileRepository.existsById(auditAccountId)) {
            accountProfileRepository.deleteById(auditAccountId)
            accountProfileRepository.flush()
        }
        socialIdentityRepository.deleteAll(identities)
        socialIdentityRepository.flush()
        verifiedPhoneIdentityRepository.findByAccountId(auditAccountId).ifPresent {
            verifiedPhoneIdentityRepository.delete(it)
            verifiedPhoneIdentityRepository.flush()
        }
        accountRepository.delete(account)
    }

    private fun requireDeveloper(accountId: Long) {
        if (!developerAccess.isDeveloper(accountId)) {
            throw ForbiddenException("Developer access is required")
        }
    }

    private fun allocateSyntheticPhoneNumber(): String {
        repeat(MAX_PHONE_ALLOCATION_ATTEMPTS) {
            val suffix = secureRandom.nextInt(10_000_000)
            val candidate = "0109${suffix.toString().padStart(7, '0')}"
            val normalized = PhoneVerificationService.normalizeKoreanMobile(candidate)
            if (verifiedPhoneIdentityRepository.findByNormalizedPhoneNumber(normalized).isEmpty) {
                return candidate
            }
        }
        throw IllegalStateException("Unable to allocate a signup audit phone number")
    }

    data class SignupAuditAccount(
        val accountId: Long,
        val accountCode: String,
        val phoneNumber: String,
        val accessToken: String,
        val refreshToken: String
    )

    companion object {
        private const val AUDIT_IDENTITY_PREFIX = "signup-audit:"
        private const val MAX_PHONE_ALLOCATION_ATTEMPTS = 20
    }
}
