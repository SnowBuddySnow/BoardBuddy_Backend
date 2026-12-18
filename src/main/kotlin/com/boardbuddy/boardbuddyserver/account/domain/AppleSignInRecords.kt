package com.boardbuddy.boardbuddyserver.account.domain

import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.io.Serializable
import java.time.LocalDateTime

/*
 * Mappings for the Sign in with Apple tables, so Hibernate validates them like every other table.
 * Reads and writes go through AppleSignInStore, which needs an atomic insert-or-fail for nonces and
 * an upsert for tokens.
 */

@Entity
@Table(name = "apple_sign_in_used_nonces")
class AppleSignInUsedNonce(
    @Id
    @Column(name = "nonce_hash", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    var nonceHash: String,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: LocalDateTime
)

@Embeddable
data class AppleSignInTokenId(
    @Column(name = "account_id", nullable = false)
    var accountId: Long = 0,

    @Column(name = "client_id", nullable = false, length = 255)
    var clientId: String = ""
) : Serializable

@Entity
@Table(name = "apple_sign_in_tokens")
class AppleSignInToken(
    @EmbeddedId
    var id: AppleSignInTokenId,

    @Column(name = "refresh_token", nullable = false, length = 512)
    var refreshToken: String,

    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime
)
