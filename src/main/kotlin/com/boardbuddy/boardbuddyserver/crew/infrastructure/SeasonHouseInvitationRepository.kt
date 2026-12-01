package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseInvitation
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime
import java.util.Optional

interface SeasonHouseInvitationRepository : JpaRepository<SeasonHouseInvitation, String> {

    @EntityGraph(attributePaths = ["seasonHouse", "createdBy", "createdByCrew", "usedByCrew"])
    fun findAllBySeasonHouseIdOrderByCreatedAtDesc(seasonHouseId: Long, pageable: Pageable): List<SeasonHouseInvitation>

    @EntityGraph(attributePaths = ["seasonHouse", "createdBy", "createdByCrew"])
    fun findByTokenHash(tokenHash: String): Optional<SeasonHouseInvitation>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from SeasonHouseInvitation i where i.tokenHash = :tokenHash")
    fun findForUpdateByTokenHash(tokenHash: String): Optional<SeasonHouseInvitation>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from SeasonHouseInvitation i where i.id = :id")
    fun findForUpdate(id: String): Optional<SeasonHouseInvitation>

    fun countBySeasonHouseIdAndUsedAtIsNullAndRevokedAtIsNullAndExpiresAtAfter(
        seasonHouseId: Long,
        now: LocalDateTime
    ): Long
}
