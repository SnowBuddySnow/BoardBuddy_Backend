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

    fun countByCreatedByIdAndUsedAtIsNullAndRevokedAtIsNullAndExpiresAtAfter(
        createdById: Long,
        now: LocalDateTime
    ): Long
}
