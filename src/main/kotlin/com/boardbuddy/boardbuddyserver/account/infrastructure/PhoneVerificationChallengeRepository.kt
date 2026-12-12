package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.PhoneVerificationChallenge
import org.springframework.data.jpa.repository.JpaRepository
import java.time.LocalDateTime

interface PhoneVerificationChallengeRepository : JpaRepository<PhoneVerificationChallenge, String> {
    fun findAllByRequestedAccountIdOrderByCreatedAtAsc(accountId: Long): List<PhoneVerificationChallenge>
    fun countByRequestedAccountIdAndCreatedAtAfter(accountId: Long, after: LocalDateTime): Long
    fun countByNormalizedPhoneNumberAndCreatedAtAfter(phoneNumber: String, after: LocalDateTime): Long
    fun countByGuestInvitationIdAndCreatedAtAfter(guestInvitationId: String, after: LocalDateTime): Long
    fun deleteAllByRequestedAccountId(accountId: Long)
}
