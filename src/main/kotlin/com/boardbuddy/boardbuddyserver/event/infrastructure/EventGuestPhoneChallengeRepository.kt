package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventGuestPhoneChallenge
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime

interface EventGuestPhoneChallengeRepository : JpaRepository<EventGuestPhoneChallenge, String> {
    // Serialize quota reservations for a phone across different events as well as the same event.
    @Modifying
    @Query(
        value = """
            INSERT INTO event_guest_phone_request_locks (phone_hash, touched_at)
            VALUES (:phoneHash, :now)
            ON DUPLICATE KEY UPDATE touched_at = :now
        """,
        nativeQuery = true
    )
    fun lockPhoneRequests(phoneHash: String, now: LocalDateTime): Int

    @Modifying
    @Query(value = "DELETE FROM event_guest_phone_request_locks WHERE touched_at < :cutoff", nativeQuery = true)
    fun deleteInactivePhoneLocks(cutoff: LocalDateTime): Int

    fun findByProofHash(proofHash: String): EventGuestPhoneChallenge?

    fun countByPhoneHashAndCreatedAtAfter(phoneHash: String, since: LocalDateTime): Long

    fun countByEventIdAndCreatedAtAfter(eventId: Long, since: LocalDateTime): Long

    @Modifying
    @Query("""
        update EventGuestPhoneChallenge challenge set challenge.codeHash = null
        where challenge.eventId = :eventId and challenge.linkHash = :linkHash
          and challenge.phoneHash = :phoneHash and challenge.codeHash is not null
    """)
    fun invalidateCodes(eventId: Long, linkHash: String, phoneHash: String): Int

    @Modifying
    @Query("delete from EventGuestPhoneChallenge challenge where challenge.createdAt < :cutoff")
    fun deleteOlderThan(cutoff: LocalDateTime): Int
}
