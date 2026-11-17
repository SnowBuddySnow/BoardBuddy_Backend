package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailVerificationChallenge
import org.springframework.data.jpa.repository.JpaRepository
import java.time.LocalDateTime
import java.util.Optional

interface SchoolEmailVerificationChallengeRepository : JpaRepository<SchoolEmailVerificationChallenge, String> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select c from SchoolEmailVerificationChallenge c where c.id = :id")
    fun lockById(id: String): Optional<SchoolEmailVerificationChallenge>
    fun findAllByAccountIdOrderByCreatedAtAsc(accountId: Long): List<SchoolEmailVerificationChallenge>
    fun findByTokenHash(tokenHash: String): Optional<SchoolEmailVerificationChallenge>
    fun countByAccountIdAndCreatedAtAfter(accountId: Long, after: LocalDateTime): Long
    fun findFirstByAccountIdOrderByCreatedAtDesc(accountId: Long): Optional<SchoolEmailVerificationChallenge>
    fun deleteAllByAccountId(accountId: Long)
}
