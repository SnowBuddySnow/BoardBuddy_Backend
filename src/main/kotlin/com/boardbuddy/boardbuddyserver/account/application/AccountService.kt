package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountConsent
import com.boardbuddy.boardbuddyserver.account.domain.AccountConsentKind
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.SocialIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountConsentRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDateTime

@Service
class AccountService(
    private val accountRepository: AccountRepository,
    private val socialIdentityRepository: SocialIdentityRepository,
    private val accountProfileRepository: AccountProfileRepository,
    private val schoolRepository: SchoolRepository,
    private val verifiedPhoneIdentityRepository: VerifiedPhoneIdentityRepository,
    private val authProperties: FoundationAuthProperties,
    private val transactionManager: PlatformTransactionManager,
    private val schoolEmailProofs: com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationChallengeRepository,
    private val signupPolicyService: SignupPolicyService,
    private val accountConsents: AccountConsentRepository,
    private val clock: Clock,
    private val nonMemberConversionService: com.boardbuddy.boardbuddyserver.event.application.NonMemberConversionService? = null
) {

    fun registerOrFindSocialAccount(command: SocialAccountCommand): Account {
        val existing = findSocialAccount(command)
        if (existing != null) return existing

        val transaction = TransactionTemplate(transactionManager)
        return try {
            transaction.execute { createSocialAccount(command) }!!
        } catch (ex: DataIntegrityViolationException) {
            // Another request may have created the same provider identity after our initial lookup.
            val concurrentlyCreated = findSocialAccount(command)
            concurrentlyCreated ?: throw ex
        }
    }

    @Transactional
    fun completeProfile(accountId: Long, command: AccountProfileCommand): AccountProfile {
        val account = accountRepository.findForCrewJoin(accountId)
            .orElseThrow { IllegalArgumentException("Account not found: $accountId") }
        if (account.status != AccountStatus.PENDING_PROFILE || accountProfileRepository.existsById(accountId)) {
            throw IllegalStateException("Account profile has already been completed")
        }
        if (command.gender == null) {
            throw IllegalArgumentException("Gender is required")
        }
        val profileType = if (command.userType == AccountType.KUSBF) AccountType.KUSBF else AccountType.REGULAR
        signupPolicyService.requireEnabled(profileType)
        if (profileType == AccountType.KUSBF && command.schoolId == null) {
            throw IllegalArgumentException("Student profile requires a school")
        }
        if (profileType == AccountType.KUSBF && !hasText(command.studentNumber)) {
            throw IllegalArgumentException("Student profile requires a student ID")
        }
        val school = if (profileType == AccountType.KUSBF) {
            schoolRepository.findByIdAndActiveTrue(command.schoolId!!)
                .orElseThrow { IllegalArgumentException("Active school not found: ${command.schoolId}") }
        } else {
            null
        }
        // Screens released before consent history send none; a screen that sends them must send them all.
        require(command.consents.isEmpty() || command.consents.map { it.kind }.toSet() == SIGNUP_CONSENTS) {
            "필수 약관과 개인정보 동의를 모두 확인해 주세요."
        }
        val normalizedPhone = PhoneVerificationService.normalizeKoreanMobile(command.phoneNumber)
        signupPolicyService.requirePhoneAllowed(normalizedPhone)
        val conversionToken = command.nonMemberConversionToken?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            checkNotNull(nonMemberConversionService) { "Non-member conversion service unavailable" }
                .verifyPhoneForSignupConversion(raw, account, normalizedPhone, authProperties.phoneVerification.isRequired)
        }
        // DEV PHONE BYPASS: local configuration may set required=false. Production forces this to true.
        // Remove this guard and keep the repository check body to restore unconditional verification.
        if (conversionToken == null && authProperties.phoneVerification.isRequired) {
            verifiedPhoneIdentityRepository.findByAccountId(accountId)
                .filter { identity -> identity.normalizedPhoneNumber == normalizedPhone }
                .orElseThrow { IllegalStateException("Phone number must be verified before profile completion") }
        }

        val profile = AccountProfile(
            account = account,
            displayName = command.displayName,
            email = normalizeOptional(command.email),
            school = school,
            studentNumber = if (profileType == AccountType.KUSBF) command.studentNumber!!.trim() else null,
            gender = command.gender!!
        )

        val savedProfile = accountProfileRepository.save(profile)
        val agreedAt = LocalDateTime.now(clock)
        accountConsents.saveAll(command.consents.distinctBy { it.kind }.map {
            AccountConsent(accountId = accountId, kind = it.kind, agreed = true,
                documentVersion = it.documentVersion, recordedAt = agreedAt)
        })
        // KUSBF is retained as the legacy storage value for a student profile.
        // It is profile metadata only; authorization remains crew-based.
        account.userType = profileType
        account.clearUniversityVerification()
        account.activate()
        command.schoolEmailChallengeId?.let { id ->
            val proof = schoolEmailProofs.lockById(id).orElseThrow { IllegalArgumentException("학교 이메일 인증을 다시 진행해 주세요.") }
            require(profileType == AccountType.KUSBF && proof.account.id == accountId && proof.school.id == school?.id &&
                proof.email.equals(profile.email?.trim(), ignoreCase = true) && proof.verifiedAt != null &&
                proof.consumedAt == null && proof.expiresAt.isAfter(java.time.LocalDateTime.now())) { "학교 또는 이메일이 변경됐습니다. 다시 인증해 주세요." }
            proof.consumedAt = java.time.LocalDateTime.now()
            account.markUniversityVerified()
        }
        if (conversionToken != null) {
            nonMemberConversionService!!.finalizeSignupConversion(conversionToken, account)
        }
        return savedProfile
    }

    /** 항상 동의 (true) or ask each time (false). Every change is kept, so a withdrawal can be shown too. */
    @Transactional
    fun updatePhoneSharing(accountId: Long, always: Boolean, documentVersion: String?): Boolean {
        val profile = accountProfileRepository.findById(accountId)
            .orElseThrow { ResourceNotFoundException("Profile not found") }
        if (profile.phoneSharingAlways != always) {
            profile.phoneSharingAlways = always
            accountConsents.save(AccountConsent(accountId = accountId, kind = AccountConsentKind.PHONE_SHARING_ALWAYS,
                agreed = always, documentVersion = documentVersion, recordedAt = LocalDateTime.now(clock)))
        }
        return profile.phoneSharingAlways
    }

    @Transactional
    fun confirmProfileType(accountId: Long, command: ProfileTypeConfirmationCommand): AccountProfile {
        val account = accountRepository.findById(accountId)
            .orElseThrow { IllegalArgumentException("Account not found: $accountId") }
        if (!account.isActive()) {
            throw IllegalStateException("Only active accounts can confirm their profile type")
        }
        if (account.userType != AccountType.GENERAL) {
            throw IllegalStateException("Profile type has already been confirmed")
        }
        if (command.userType != AccountType.REGULAR && command.userType != AccountType.KUSBF) {
            throw IllegalArgumentException("Profile type must be REGULAR or KUSBF")
        }

        val profile = accountProfileRepository.findByAccount(account)
            .orElseThrow { IllegalStateException("Account profile not found") }

        if (command.userType == AccountType.KUSBF) {
            if (!hasText(command.displayName)) {
                throw IllegalArgumentException("Student profile requires a real name")
            }
            if (command.schoolId == null) {
                throw IllegalArgumentException("Student profile requires a school")
            }
            if (!hasText(command.studentNumber)) {
                throw IllegalArgumentException("Student profile requires a student ID")
            }
            val school = schoolRepository.findByIdAndActiveTrue(command.schoolId)
                .orElseThrow { IllegalArgumentException("Active school not found: ${command.schoolId}") }
            val studentNumber = command.studentNumber!!.trim()

            profile.confirmStudentIdentity(command.displayName!!.trim(), school, studentNumber)
            if (hasText(command.email)) {
                profile.updateEmail(normalizeOptional(command.email))
            }
        } else {
            profile.clearStudentIdentity()
        }
        account.userType = command.userType
        account.clearUniversityVerification()
        return profile
    }

    private fun hasText(value: String?): Boolean {
        return !value.isNullOrBlank()
    }

    private fun normalizeOptional(value: String?): String? {
        return if (hasText(value)) value!!.trim() else null
    }

    private fun createSocialAccount(command: SocialAccountCommand): Account {
        val account = accountRepository.save(Account())
        val identity = SocialIdentity(
            account = account,
            provider = command.provider,
            providerUserId = command.providerUserId,
            email = command.email,
            profileImageUrl = command.profileImageUrl
        )
        // Flush inside this transaction so a unique-key race is caught by the caller.
        socialIdentityRepository.saveAndFlush(identity)
        return account
    }

    private fun findSocialAccount(command: SocialAccountCommand): Account? {
        return socialIdentityRepository.findAccountByProviderAndProviderUserId(
            command.provider,
            command.providerUserId
        ).orElse(null)
    }

    private companion object {
        val SIGNUP_CONSENTS = AccountConsentKind.entries.filter { it.signup }.toSet()
    }
}
