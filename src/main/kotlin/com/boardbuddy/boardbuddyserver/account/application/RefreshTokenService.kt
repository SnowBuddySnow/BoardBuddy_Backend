package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.RefreshSession
import com.boardbuddy.boardbuddyserver.account.domain.RefreshToken
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.RefreshSessionRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.RefreshTokenRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.time.Clock
import java.time.LocalDateTime
import java.util.HexFormat
import java.util.UUID

class InvalidRefreshTokenException : RuntimeException("Authentication session is no longer valid. Sign in again.")

@Service
class RefreshTokenService(
    private val accounts: AccountRepository,
    private val sessions: RefreshSessionRepository,
    private val tokens: RefreshTokenRepository,
    private val jwt: FoundationJwtService,
    private val clock: Clock = Clock.systemUTC()
) {
    data class TokenPair(val accessToken: String, val refreshToken: String)

    @Transactional
    fun issue(accountId: Long): String {
        val account = accounts.findById(accountId).orElseThrow { InvalidRefreshTokenException() }
        requireUsable(account.status)
        val session = sessions.save(RefreshSession(UUID.randomUUID().toString(), account, LocalDateTime.now(clock)))
        return issueFor(session)
    }

    // A detected replay must commit revocation even though the request returns 401.
    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = [InvalidRefreshTokenException::class])
    fun rotate(value: String): TokenPair {
        try {
            if (!jwt.isRefreshToken(value)) throw InvalidRefreshTokenException()
        } catch (ex: IllegalArgumentException) { throw InvalidRefreshTokenException() }
        val hash = hash(value)
        val sessionId = tokens.sessionIdForHash(hash).orElseThrow { InvalidRefreshTokenException() }
        val session = sessions.findForUpdate(sessionId).orElseThrow { InvalidRefreshTokenException() }
        val token = tokens.findById(hash).orElseThrow { InvalidRefreshTokenException() }
        requireUsable(session.account.status)
        val now = LocalDateTime.now(clock)
        if (session.revokedAt != null || !token.expiresAt.isAfter(now)) throw InvalidRefreshTokenException()
        if (token.consumedAt != null) {
            session.revokedAt = now
            throw InvalidRefreshTokenException()
        }
        token.consumedAt = now
        return TokenPair(jwt.generateAccessToken(session.account.id), issueFor(session))
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    fun revoke(value: String) {
        // Possession of the exact opaque hash is sufficient to revoke even an expired token.
        val id = tokens.sessionIdForHash(hash(value)).orElse(null) ?: return
        sessions.findForUpdate(id).ifPresent { if (it.revokedAt == null) it.revokedAt = LocalDateTime.now(clock) }
    }

    @Transactional
    fun deleteAllForAccount(accountId: Long) {
        val accountSessions = sessions.findAllByAccountId(accountId)
        if (accountSessions.isEmpty()) return
        tokens.deleteAllBySessionIdIn(accountSessions.map { it.id })
        tokens.flush()
        sessions.deleteAll(accountSessions)
        sessions.flush()
    }

    private fun issueFor(session: RefreshSession): String {
        val value = jwt.generateRefreshToken(session.account.id)
        val expires = LocalDateTime.ofInstant(jwt.getExpiration(value), clock.zone)
        tokens.save(RefreshToken(hash(value), session, expires))
        return value
    }

    private fun requireUsable(status: AccountStatus) {
        if (status == AccountStatus.DELETED || status == AccountStatus.SUSPENDED) throw InvalidRefreshTokenException()
    }

    private fun hash(value: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))
}
