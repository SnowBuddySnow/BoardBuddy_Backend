package com.boardbuddy.boardbuddyserver.developer.domain

import jakarta.persistence.*
import java.time.LocalDateTime
import java.util.UUID

/** The bearer secret is returned once; only its SHA-256 digest is persisted. */
@Entity
@Table(name = "developer_agent_grants")
class DeveloperAgentGrant(
    @Id @Column(length = 36) var id: String = UUID.randomUUID().toString(),
    @Column(name = "developer_account_id", nullable = false) var developerAccountId: Long,
    @Column(name = "agent_name", nullable = false, length = 100) var agentName: String,
    @Column(name = "token_hash", nullable = false, unique = true, length = 64) var tokenHash: String,
    @Column(nullable = false, length = 500) var scopes: String,
    @Column(name = "expires_at", nullable = false) var expiresAt: LocalDateTime,
    @Column(name = "created_at", nullable = false) var createdAt: LocalDateTime,
    @Column(name = "revoked_at") var revokedAt: LocalDateTime? = null
)

enum class DeveloperScope {
    USER_READ, USER_WRITE, CREW_READ, CREW_WRITE, INVITATION_READ, INVITATION_WRITE, AUDIT_READ,
    /** Aggregates without personal data. The only scope allowed in a long-lived grant. */
    MONITOR_READ;

    companion object {
        const val MAX_GRANT_MINUTES = 1_440
        const val MAX_MONITOR_GRANT_MINUTES = 90 * 1_440

        fun maxGrantMinutes(scopes: Set<DeveloperScope>): Int =
            if (scopes == setOf(MONITOR_READ)) MAX_MONITOR_GRANT_MINUTES else MAX_GRANT_MINUTES
    }
}

@Entity
@Table(name = "developer_operation_audits")
class DeveloperOperationAudit(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @Column(name = "developer_account_id", nullable = false) var developerAccountId: Long,
    @Column(name = "agent_grant_id", length = 36) var agentGrantId: String? = null,
    @Column(name = "operation", nullable = false, length = 80) var operation: String,
    @Column(name = "resource_type", nullable = false, length = 30) var resourceType: String,
    @Column(name = "resource_id", nullable = false, length = 100) var resourceId: String,
    @Column(nullable = false, length = 500) var reason: String,
    @Column(name = "before_state", columnDefinition = "TEXT") var beforeState: String? = null,
    @Column(name = "after_state", columnDefinition = "TEXT") var afterState: String? = null,
    @Column(name = "created_at", nullable = false) var createdAt: LocalDateTime
)
