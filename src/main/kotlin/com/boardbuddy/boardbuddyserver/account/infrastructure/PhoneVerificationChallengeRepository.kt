package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.PhoneVerificationChallenge
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime
import java.util.Optional

interface PhoneVerificationChallengeRepository : JpaRepository<PhoneVerificationChallenge, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select challenge from PhoneVerificationChallenge challenge where challenge.id = :id")
    fun lockById(id: String): Optional<PhoneVerificationChallenge>

    fun findAllByRequestedAccountIdOrderByCreatedAtAsc(accountId: Long): List<PhoneVerificationChallenge>
    fun countByRequestedAccountIdAndCreatedAtAfter(accountId: Long, after: LocalDateTime): Long
    fun countByNormalizedPhoneNumberAndCreatedAtAfter(phoneNumber: String, after: LocalDateTime): Long
    fun countByGuestInvitationIdAndCreatedAtAfter(guestInvitationId: String, after: LocalDateTime): Long
    fun deleteAllByRequestedAccountId(accountId: Long)
}
