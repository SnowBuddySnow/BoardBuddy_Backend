package com.boardbuddy.boardbuddyserver.developer.infrastructure

import com.boardbuddy.boardbuddyserver.developer.domain.*
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime
import java.util.Optional

interface DeveloperAgentGrantRepository : JpaRepository<DeveloperAgentGrant, String> {
    fun findByTokenHash(tokenHash: String): Optional<DeveloperAgentGrant>
    fun findAllByDeveloperAccountIdOrderByCreatedAtDesc(developerAccountId: Long, pageable: Pageable): List<DeveloperAgentGrant>
    @Query("select g from DeveloperAgentGrant g where g.developerAccountId = :developerAccountId and g.revokedAt is null and g.expiresAt > :now order by g.createdAt desc")
    fun findActive(developerAccountId: Long, now: LocalDateTime): List<DeveloperAgentGrant>
    fun countByDeveloperAccountIdAndRevokedAtIsNullAndExpiresAtAfter(developerAccountId: Long, now: LocalDateTime): Long
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select g from DeveloperAgentGrant g where g.id = :id")
    fun lockForUse(id: String): Optional<DeveloperAgentGrant>
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from DeveloperAgentGrant g where g.id = :id")
    fun lockForRevoke(id: String): Optional<DeveloperAgentGrant>
}

interface DeveloperOperationAuditRepository : JpaRepository<DeveloperOperationAudit, Long> {
    fun findAllByIdLessThanOrderByIdDesc(beforeId: Long, pageable: Pageable): List<DeveloperOperationAudit>
}
