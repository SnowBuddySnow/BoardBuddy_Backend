package com.boardbuddy.boardbuddyserver.account.infrastructure

import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDateTime

/** Rows behind Sign in with Apple: used nonces and the refresh tokens kept for revocation. */
@Repository
class AppleSignInStore(private val jdbc: JdbcTemplate) {

    /** Records a nonce as used. False when it was already used: the request is a replay. */
    fun markNonceUsed(nonceHash: String, expiresAt: LocalDateTime, now: LocalDateTime): Boolean {
        jdbc.update("DELETE FROM apple_sign_in_used_nonces WHERE expires_at < ?", now)
        return try {
            jdbc.update("INSERT INTO apple_sign_in_used_nonces (nonce_hash, expires_at) VALUES (?, ?)", nonceHash, expiresAt)
            true
        } catch (_: DuplicateKeyException) {
            false
        }
    }

    fun saveToken(accountId: Long, clientId: String, refreshToken: String, now: LocalDateTime) {
        jdbc.update(
            """
            INSERT INTO apple_sign_in_tokens (account_id, client_id, refresh_token, updated_at) VALUES (?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE refresh_token = VALUES(refresh_token), updated_at = VALUES(updated_at)
            """.trimIndent(),
            accountId, clientId, refreshToken, now
        )
    }

    /**
     * Moves an account's Apple tokens to the account it is merged into, so deleting that account can
     * still revoke them. A token the target already holds for the same client is replaced by the
     * moved one, which is the more recent sign-in.
     */
    fun moveTokens(sourceAccountId: Long, targetAccountId: Long) {
        if (sourceAccountId == targetAccountId) return
        val moved = jdbc.query(
            "SELECT client_id, refresh_token, updated_at FROM apple_sign_in_tokens WHERE account_id = ? FOR UPDATE",
            { rs, _ -> Triple(rs.getString("client_id"), rs.getString("refresh_token"), rs.getObject("updated_at", LocalDateTime::class.java)) },
            sourceAccountId
        )
        if (moved.isEmpty()) return
        moved.forEach { (clientId, refreshToken, updatedAt) -> saveToken(targetAccountId, clientId, refreshToken, updatedAt) }
        jdbc.update("DELETE FROM apple_sign_in_tokens WHERE account_id = ?", sourceAccountId)
    }

    data class StoredToken(val clientId: String, val refreshToken: String)

    /** Removes the account's Apple tokens and returns them so they can be revoked with Apple. */
    fun takeTokens(accountId: Long): List<StoredToken> {
        val tokens = jdbc.query(
            "SELECT client_id, refresh_token FROM apple_sign_in_tokens WHERE account_id = ? FOR UPDATE",
            { rs, _ -> StoredToken(rs.getString("client_id"), rs.getString("refresh_token")) },
            accountId
        )
        jdbc.update("DELETE FROM apple_sign_in_tokens WHERE account_id = ?", accountId)
        return tokens
    }
}
