package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.crew.domain.CrewInvitation
import com.boardbuddy.boardbuddyserver.crew.domain.CrewInvitationRedemption
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDateTime
import java.util.Optional

interface CrewInvitationRepository : JpaRepository<CrewInvitation, String> {
    fun findByTokenHash(tokenHash: String): Optional<CrewInvitation>
    @Query("select invitation.id as id, invitation.crew.id as crewId from CrewInvitation invitation where invitation.tokenHash = :hash")
    fun referenceForHash(@Param("hash") hash: String): Optional<InvitationReference>
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select invitation from CrewInvitation invitation where invitation.id = :id")
    fun findForUpdate(@Param("id") id: String): Optional<CrewInvitation>
    fun findAllByCrewIdOrderByCreatedAtDesc(crewId: Long, pageable: Pageable): List<CrewInvitation>
    fun countByCrewIdAndRevokedAtIsNullAndExpiresAtAfter(crewId: Long, now: LocalDateTime): Long
    fun findAllByCrewIdAndRevokedAtIsNullAndExpiresAtAfter(crewId: Long, now: LocalDateTime): List<CrewInvitation>
}
interface InvitationReference { val id: String; val crewId: Long }
interface CrewInvitationRedemptionRepository : JpaRepository<CrewInvitationRedemption, Long> {
    fun findByInvitationIdAndAccountId(invitationId: String, accountId: Long): Optional<CrewInvitationRedemption>
}
