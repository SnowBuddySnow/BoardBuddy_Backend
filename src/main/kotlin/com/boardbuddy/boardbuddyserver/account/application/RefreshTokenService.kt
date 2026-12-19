package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.RefreshSession
import com.boardbuddy.boardbuddyserver.account.domain.RefreshToken
import com.boardbuddy.boardbuddyserver.account.domain.SessionClient
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.RefreshSessionRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.RefreshTokenRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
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
    private val authProperties: FoundationAuthProperties,
    private val clock: Clock = Clock.systemUTC()
) {
    data class TokenPair(val accessToken: String, val refreshToken: String)

    /**
     * Starts a new refresh session. Every sign-in path (OAuth, Apple, phone and signup flows) issues
     * here, so the client type defaults to the one the current request declares.
     */
    @Transactional
    fun issue(accountId: Long, client: SessionClient = currentRequestClient()): String {
        val account = accounts.findById(accountId).orElseThrow { InvalidRefreshTokenException() }
        requireUsable(account.status)
        val session = sessions.save(
            RefreshSession(UUID.randomUUID().toString(), account, LocalDateTime.now(clock), clientType = client)
        )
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

    /**
     * Spends a live browser session to hand it to the native app, and returns its account. The token
     * is consumed and its session revoked, so one Web session yields at most one native handoff and a
     * signed-out session yields none. A token that was already used is a replay: like [rotate], the
     * session is revoked. Joins the caller's transaction, which must use READ COMMITTED and must not
     * roll back on [InvalidRefreshTokenException].
     *
     * Nothing changes when [accept] rejects the account, so a member who still has to finish signing
     * up keeps their Web session.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = [InvalidRefreshTokenException::class])
    fun consumeForHandoff(value: String?, accept: (Account) -> Unit): Account {
        val presented = value?.trim().orEmpty()
        if (presented.isEmpty() || presented.length > MAX_TOKEN_LENGTH) throw InvalidRefreshTokenException()
        try {
            if (!jwt.isRefreshToken(presented)) throw InvalidRefreshTokenException()
        } catch (ex: IllegalArgumentException) { throw InvalidRefreshTokenException() }
        val hash = hash(presented)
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
        // Only a browser session can be handed over; a native session is left untouched.
        if (session.clientType != SessionClient.WEB) throw InvalidRefreshTokenException()
        accept(session.account)
        token.consumedAt = now
        session.revokedAt = now
        return session.account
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

    // Rotation re-issues for the same session, so a native session keeps its longer rolling lifetime.
    private fun issueFor(session: RefreshSession): String {
        val lifetime = when (session.clientType) {
            SessionClient.NATIVE -> authProperties.jwt.nativeRefreshTokenExpiration
            SessionClient.WEB -> authProperties.jwt.refreshTokenExpiration
        }
        val value = jwt.generateRefreshToken(session.account.id, lifetime)
        val expires = LocalDateTime.ofInstant(jwt.getExpiration(value), clock.zone)
        tokens.save(RefreshToken(hash(value), session, expires))
        return value
    }

    private fun currentRequestClient(): SessionClient {
        val request = (RequestContextHolder.getRequestAttributes() as? ServletRequestAttributes)?.request
        return SessionClient.fromHeader(request?.getHeader(SessionClient.HEADER))
    }

    private fun requireUsable(status: AccountStatus) {
        if (status == AccountStatus.DELETED || status == AccountStatus.SUSPENDED) throw InvalidRefreshTokenException()
    }

    private companion object {
        // Refresh tokens are compact JWTs; anything longer is not one of ours.
        const val MAX_TOKEN_LENGTH = 4096
    }

    private fun hash(value: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))
}
