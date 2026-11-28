package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventGuestPhoneChallenge
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime

interface EventGuestPhoneChallengeRepository : JpaRepository<EventGuestPhoneChallenge, String> {
    fun findByProofHash(proofHash: String): EventGuestPhoneChallenge?

    fun countByPhoneFingerprintAndCreatedAtAfter(phoneFingerprint: String, since: LocalDateTime): Long

    fun countByEventIdAndCreatedAtAfter(eventId: Long, since: LocalDateTime): Long

    @Modifying
    @Query("""
        update EventGuestPhoneChallenge challenge set challenge.codeHash = null
        where challenge.eventId = :eventId and challenge.phoneFingerprint = :fingerprint
          and ((:linkRevision is not null and challenge.linkRevision = :linkRevision)
            or (:applicationNumber is not null and challenge.applicationNumber = :applicationNumber))
          and challenge.codeHash is not null and challenge.expiresAt > :now
    """)
    fun invalidateCodes(eventId: Long, linkRevision: Long?, applicationNumber: Long?, fingerprint: String, now: LocalDateTime): Int

    @Modifying
    @Query("delete from EventGuestPhoneChallenge challenge where challenge.createdAt < :cutoff")
    fun deleteOlderThan(cutoff: LocalDateTime): Int
}
