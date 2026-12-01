package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsent
import com.boardbuddy.boardbuddyserver.event.domain.NonMemberConversionToken
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventNonMemberConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventNonMemberParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.NonMemberConversionTokenRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.NonMemberProfileRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDateTime
import java.util.HexFormat

@Service
class NonMemberConversionService(
    private val conversionTokens: NonMemberConversionTokenRepository,
    private val nonMemberProfiles: NonMemberProfileRepository,
    private val nonMemberParticipants: EventNonMemberParticipantRepository,
    private val nonMemberConsents: EventNonMemberConsentRepository,
    private val memberParticipants: EventParticipantRepository,
    private val memberConsents: EventParticipantConsentRepository,
    private val verifiedPhones: VerifiedPhoneIdentityRepository,
    private val accounts: AccountRepository,
    private val schools: SchoolRepository,
    private val clock: Clock
) {
    @Transactional(readOnly = true)
    fun prefill(accountId: Long, rawToken: String): ConversionPrefillView {
        val token = findActiveToken(rawToken)
        val profile = token.nonMember
        val phone = token.normalizedPhoneNumber
        val existingOwner = verifiedPhones.findByNormalizedPhoneNumber(phone).orElse(null)
        val existingConflict = existingOwner != null && existingOwner.account.id != accountId
        val resolvedSchoolId = profile.affiliatedSchool?.takeIf { it.active }?.id
            ?: profile.affiliatedSchoolName?.let { name ->
                schools.findAllByActiveTrue().firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }?.id
            }
        val pendingLinks = nonMemberParticipants.findByNonMemberIdAndConvertedParticipantIsNullOrderByJoinedAtAsc(profile.id!!)
        return ConversionPrefillView(
            valid = true,
            name = profile.name,
            phoneNumber = formatKoreanMobile(phone),
            maskedPhone = profile.maskedPhone(),
            schoolId = resolvedSchoolId,
            schoolName = profile.affiliatedSchoolName,
            crewName = profile.affiliatedCrewName,
            linkedEventCount = pendingLinks.size,
            existingPhoneConflict = existingConflict
        )
    }

    /**
     * Called inside AccountService.completeProfile transaction:
     * - If the submitted phone matches the verified non-member phone, carries over verification without a second SMS.
     * - If the user changed their phone number, requires fresh SMS OTP verification already present on the account.
     */
    @Transactional
    fun verifyPhoneForSignupConversion(
        rawToken: String,
        account: Account,
        submittedNormalizedPhone: String,
        phoneVerificationRequired: Boolean
    ): NonMemberConversionToken {
        val token = lockActiveToken(rawToken)
        val now = now()
        if (submittedNormalizedPhone == token.normalizedPhoneNumber) {
            val existing = verifiedPhones.findByNormalizedPhoneNumber(submittedNormalizedPhone).orElse(null)
            if (existing != null && existing.account.id != account.id) {
                throw IllegalStateException("This phone number is already linked to another BoardBuddy account")
            }
            if (existing == null && verifiedPhones.findByAccountId(account.id!!).isEmpty) {
                verifiedPhones.save(
                    VerifiedPhoneIdentity(
                        account = account,
                        normalizedPhoneNumber = submittedNormalizedPhone,
                        verifiedAt = token.nonMember.phoneVerifiedAt ?: now
                    )
                )
            }
        } else if (phoneVerificationRequired) {
            verifiedPhones.findByAccountId(account.id!!)
                .filter { it.normalizedPhoneNumber == submittedNormalizedPhone }
                .orElseThrow { IllegalStateException("Changed phone number must be re-verified via SMS before signup") }
        }
        return token
    }

    @Transactional
    fun finalizeSignupConversion(token: NonMemberConversionToken, account: Account): Int {
        return consumeAndMigrate(token, account)
    }

    @Transactional
    fun linkExistingActiveAccount(accountId: Long, rawToken: String): ConversionLinkResult {
        val account = accounts.findById(accountId)
            .orElseThrow { ResourceNotFoundException("Account not found") }
        if (account.status != AccountStatus.ACTIVE) {
            throw ForbiddenException("Complete your student profile before linking applications")
        }
        val token = lockActiveToken(rawToken)
        val accountPhone = verifiedPhones.findByAccountId(accountId).orElse(null)?.normalizedPhoneNumber
        if (accountPhone != null && accountPhone != token.normalizedPhoneNumber) {
            throw ForbiddenException("The signed-in account phone number does not match the non-member application")
        }
        val migrated = consumeAndMigrate(token, account)
        return ConversionLinkResult(migratedEventCount = migrated)
    }

    private fun consumeAndMigrate(token: NonMemberConversionToken, account: Account): Int {
        val now = now()
        val profile = nonMemberProfiles.findByIdForUpdate(token.nonMember.id!!)
            .orElseThrow { ResourceNotFoundException("Non-member profile not found") }
        if (profile.convertedAccount != null && profile.convertedAccount!!.id != account.id) {
            throw IllegalStateException("This non-member profile has already been converted to another account")
        }

        val pendingParticipations = nonMemberParticipants.findByNonMemberIdAndConvertedParticipantIsNullOrderByJoinedAtAsc(profile.id!!)
        var migratedCount = 0
        for (nm in pendingParticipations) {
            val existingMember = memberParticipants.findByEventIdAndAccountId(nm.event.id!!, account.id!!).orElse(null)
            if (existingMember != null) {
                // Keep existing member record, preserve snapshot if empty, and link to prevent duplicate roster rows.
                if (existingMember.declaredSchoolName == null) existingMember.declaredSchoolName = nm.declaredSchoolName
                if (existingMember.declaredCrewName == null) existingMember.declaredCrewName = nm.declaredCrewName
                if (existingMember.convertedFromNonMemberId == null) existingMember.convertedFromNonMemberId = profile.id
                memberParticipants.save(existingMember)
                nm.convertedParticipant = existingMember
                nonMemberParticipants.save(nm)
                continue
            }

            val created = memberParticipants.saveAndFlush(
                EventParticipant(
                    event = nm.event,
                    account = account,
                    status = nm.status,
                    paymentStatus = nm.paymentStatus,
                    managerMemo = nm.managerMemo,
                    joinedAt = nm.joinedAt,
                    cancelledAt = nm.cancelledAt,
                    cancellationReason = nm.cancellationReason,
                    consentCompletedAt = nm.joinedAt,
                    declaredSchoolName = nm.declaredSchoolName,
                    declaredCrewName = nm.declaredCrewName,
                    convertedFromNonMemberId = profile.id
                )
            )
            val nmConsents = nonMemberConsents.findByParticipantIdOrderByConsentItemDisplayOrderAscConsentItemIdAsc(nm.id!!)
            for (c in nmConsents) {
                memberConsents.save(
                    EventParticipantConsent(
                        participant = created,
                        consentItem = c.consentItem,
                        agreed = c.agreed,
                        responseText = c.responseText,
                        documentVersion = c.documentVersion,
                        titleSnapshot = c.titleSnapshot,
                        contentSnapshot = c.contentSnapshot,
                        contentHash = c.contentHash,
                        respondedAt = c.respondedAt
                    )
                )
            }
            nm.convertedParticipant = created
            nonMemberParticipants.save(nm)
            migratedCount += 1
        }

        profile.convertedAccount = account
        profile.convertedAt = now
        nonMemberProfiles.save(profile)

        token.consumedAt = now
        token.consumedByAccount = account
        conversionTokens.save(token)
        return migratedCount
    }

    private fun findActiveToken(rawToken: String): NonMemberConversionToken {
        val token = conversionTokens.findByTokenHash(sha256(rawToken.trim()))
            .orElseThrow { ForbiddenException("Conversion token is invalid or expired") }
        validateTokenState(token)
        return token
    }

    private fun lockActiveToken(rawToken: String): NonMemberConversionToken {
        val token = conversionTokens.findByTokenHashForUpdate(sha256(rawToken.trim()))
            .orElseThrow { ForbiddenException("Conversion token is invalid or expired") }
        validateTokenState(token)
        return token
    }

    private fun validateTokenState(token: NonMemberConversionToken) {
        if (token.consumedAt != null || !token.expiresAt.isAfter(now())) {
            throw ForbiddenException("Conversion token is invalid or expired")
        }
        if (token.nonMember.convertedAccount != null) {
            throw IllegalStateException("This non-member application has already been linked to an account")
        }
    }

    private fun formatKoreanMobile(normalized: String): String {
        val rawDigits = normalized.filter(Char::isDigit)
        val digits = if (rawDigits.startsWith("82")) "0" + rawDigits.drop(2) else rawDigits
        return if (digits.length == 11 && (digits.startsWith("010") || digits.startsWith("070"))) {
            "${digits.substring(0, 3)}-${digits.substring(3, 7)}-${digits.substring(7)}"
        } else {
            normalized
        }
    }

    private fun sha256(value: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8)))

    private fun now(): LocalDateTime = LocalDateTime.now(clock)

    data class ConversionPrefillView(
        val valid: Boolean,
        val name: String?,
        val phoneNumber: String,
        val maskedPhone: String?,
        val schoolId: Long?,
        val schoolName: String?,
        val crewName: String?,
        val linkedEventCount: Int,
        val existingPhoneConflict: Boolean
    )

    data class ConversionLinkResult(val migratedEventCount: Int)
}
