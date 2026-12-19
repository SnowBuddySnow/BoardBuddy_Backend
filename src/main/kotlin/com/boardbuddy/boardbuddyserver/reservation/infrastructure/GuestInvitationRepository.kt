package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.reservation.domain.GuestInvitation
import com.boardbuddy.boardbuddyserver.reservation.domain.GuestInvitationTargetType
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime
import java.util.Optional

interface GuestInvitationRepository : JpaRepository<GuestInvitation, String> {
    fun findByTokenHash(tokenHash: String): Optional<GuestInvitation>
    fun findByBookingTokenHash(bookingTokenHash: String): Optional<GuestInvitation>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from GuestInvitation g where g.bookingTokenHash = :bookingTokenHash")
    fun findForUpdateByBookingTokenHash(bookingTokenHash: String): Optional<GuestInvitation>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from GuestInvitation g where g.tokenHash = :tokenHash")
    fun findForUpdateByTokenHash(tokenHash: String): Optional<GuestInvitation>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from GuestInvitation g where g.id = :id")
    fun findForUpdate(id: String): Optional<GuestInvitation>

    fun findAllByCreatedByIdAndTargetTypeAndCrewIdOrderByCreatedAtDesc(
        createdById: Long,
        targetType: GuestInvitationTargetType,
        crewId: Long,
        pageable: Pageable
    ): List<GuestInvitation>

    fun findAllByCreatedByIdAndTargetTypeAndEventIdOrderByCreatedAtDesc(
        createdById: Long,
        targetType: GuestInvitationTargetType,
        eventId: Long,
        pageable: Pageable
    ): List<GuestInvitation>

    /**
     * The member's links that can still be revoked, however old: not revoked and not expired. A used
     * SEASON link stays revocable (revoking withdraws the guest's access); a used EVENT link does not.
     */
    @Query(
        "select g from GuestInvitation g where g.createdBy.id = :createdById and g.targetType = :targetType " +
            "and g.crew.id = :crewId and g.revokedAt is null and g.expiresAt > :now order by g.createdAt desc"
    )
    fun findOpenForCrew(createdById: Long, targetType: GuestInvitationTargetType, crewId: Long, now: LocalDateTime, pageable: Pageable): List<GuestInvitation>

    @Query(
        "select g from GuestInvitation g where g.createdBy.id = :createdById and g.targetType = :targetType " +
            "and g.event.id = :eventId and g.usedAt is null and g.revokedAt is null and g.expiresAt > :now order by g.createdAt desc"
    )
    fun findOpenForEvent(createdById: Long, targetType: GuestInvitationTargetType, eventId: Long, now: LocalDateTime, pageable: Pageable): List<GuestInvitation>

    fun countByCreatedByIdAndUsedAtIsNullAndRevokedAtIsNullAndExpiresAtAfter(
        createdById: Long,
        now: LocalDateTime
    ): Long
}
