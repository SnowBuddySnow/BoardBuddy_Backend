package com.boardbuddy.boardbuddyserver.account.domain

import jakarta.persistence.*
import java.time.LocalDateTime

@Entity
@Table(name = "refresh_sessions")
class RefreshSession(
    @Id @Column(length = 36) var id: String,
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "account_id") var account: Account,
    @Column(name = "created_at", nullable = false) var createdAt: LocalDateTime,
    @Column(name = "revoked_at") var revokedAt: LocalDateTime? = null,
    @Enumerated(EnumType.STRING) @Column(name = "client_type", nullable = false, length = 16)
    var clientType: SessionClient = SessionClient.WEB
)

@Entity
@Table(name = "refresh_tokens")
class RefreshToken(
    @Id @Column(name = "token_hash", length = 64) var tokenHash: String,
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "session_id") var session: RefreshSession,
    @Column(name = "expires_at", nullable = false) var expiresAt: LocalDateTime,
    @Column(name = "consumed_at") var consumedAt: LocalDateTime? = null
)
