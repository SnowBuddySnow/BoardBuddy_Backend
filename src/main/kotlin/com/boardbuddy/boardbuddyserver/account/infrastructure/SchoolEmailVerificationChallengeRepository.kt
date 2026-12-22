package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailVerificationChallenge
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime
import java.util.Optional

interface SchoolEmailVerificationChallengeRepository : JpaRepository<SchoolEmailVerificationChallenge, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from SchoolEmailVerificationChallenge c where c.id = :id")
    fun lockById(id: String): Optional<SchoolEmailVerificationChallenge>
    fun findAllByAccountIdOrderByCreatedAtAsc(accountId: Long): List<SchoolEmailVerificationChallenge>
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findByTokenHash(tokenHash: String): Optional<SchoolEmailVerificationChallenge>
    fun countByAccountIdAndCreatedAtAfter(accountId: Long, after: LocalDateTime): Long
    fun findFirstByAccountIdOrderByCreatedAtDesc(accountId: Long): Optional<SchoolEmailVerificationChallenge>
    fun deleteAllByAccountId(accountId: Long)
}
