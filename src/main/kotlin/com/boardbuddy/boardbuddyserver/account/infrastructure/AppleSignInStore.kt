package com.boardbuddy.boardbuddyserver.account.infrastructure

import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Repository
import java.sql.Statement
import java.time.LocalDateTime

/** Rows behind Sign in with Apple: used nonces, the refresh tokens kept for revocation, and the revocation queue. */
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

    /**
     * Moves the account's Apple tokens into the revocation queue, in the caller's transaction, and
     * returns the queued row IDs. If the transaction rolls back, the tokens stay with the account.
     */
    fun queueRevocations(accountId: Long, now: LocalDateTime): List<Long> {
        val tokens = jdbc.query(
            "SELECT client_id, refresh_token FROM apple_sign_in_tokens WHERE account_id = ? FOR UPDATE",
            { rs, _ -> StoredToken(rs.getString("client_id"), rs.getString("refresh_token")) },
            accountId
        )
        val ids = tokens.map { token ->
            val keys = GeneratedKeyHolder()
            jdbc.update({ connection ->
                connection.prepareStatement(
                    "INSERT INTO apple_sign_in_revocations (client_id, refresh_token, attempts, next_attempt_at, created_at) VALUES (?, ?, 0, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS
                ).apply {
                    setString(1, token.clientId)
                    setString(2, token.refreshToken)
                    setObject(3, now)
                    setObject(4, now)
                }
            }, keys)
            keys.key!!.toLong()
        }
        jdbc.update("DELETE FROM apple_sign_in_tokens WHERE account_id = ?", accountId)
        return ids
    }

    /** Queued revocations due at [now] that have attempts left, oldest first, with their attempt counts. */
    fun dueRevocations(now: LocalDateTime, maxAttempts: Int, limit: Int): List<Pair<Long, Int>> = jdbc.query(
        "SELECT id, attempts FROM apple_sign_in_revocations WHERE attempts < ? AND next_attempt_at <= ? ORDER BY next_attempt_at, id LIMIT ?",
        { rs, _ -> rs.getLong("id") to rs.getInt("attempts") },
        maxAttempts, now, limit
    )

    /**
     * Claims a queued revocation for one attempt by counting it and pushing its next attempt to
     * [retryAt] before Apple is called, so another instance or a crash mid-call cannot run it twice
     * at once and a failed call is retried later. Null when the row is gone, not due, or was claimed
     * by someone else since [attempts] was read.
     */
    fun claimRevocation(id: Long, attempts: Int, now: LocalDateTime, retryAt: LocalDateTime): ClaimedRevocation? {
        val claimed = jdbc.update(
            "UPDATE apple_sign_in_revocations SET attempts = attempts + 1, next_attempt_at = ? WHERE id = ? AND attempts = ? AND next_attempt_at <= ?",
            retryAt, id, attempts, now
        )
        if (claimed != 1) return null
        return jdbc.query(
            "SELECT client_id, refresh_token, attempts FROM apple_sign_in_revocations WHERE id = ?",
            { rs, _ -> ClaimedRevocation(id, rs.getString("client_id"), rs.getString("refresh_token"), rs.getInt("attempts")) },
            id
        ).singleOrNull()
    }

    fun deleteRevocation(id: Long) {
        jdbc.update("DELETE FROM apple_sign_in_revocations WHERE id = ?", id)
    }

    class ClaimedRevocation(val id: Long, val clientId: String, val refreshToken: String, val attempts: Int) {
        override fun toString() = "ClaimedRevocation(id=$id, attempts=$attempts)"
    }
}
