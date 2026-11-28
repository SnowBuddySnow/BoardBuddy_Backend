package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.NonMemberPhoneChallenge
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.time.LocalDateTime
import java.util.Optional

@Repository
interface NonMemberPhoneChallengeRepository : JpaRepository<NonMemberPhoneChallenge, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from NonMemberPhoneChallenge c where c.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): Optional<NonMemberPhoneChallenge>

    fun findByProofHash(proofHash: String): Optional<NonMemberPhoneChallenge>

    fun countByPhoneFingerprintAndCreatedAtAfter(phoneFingerprint: String, createdAt: LocalDateTime): Long

    fun countByEventIdAndCreatedAtAfter(eventId: Long, createdAt: LocalDateTime): Long
}
