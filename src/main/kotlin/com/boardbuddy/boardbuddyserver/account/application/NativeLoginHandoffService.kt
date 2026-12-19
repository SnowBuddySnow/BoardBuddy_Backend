package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.NativeLoginHandoff
import com.boardbuddy.boardbuddyserver.account.domain.SessionClient
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.NativeLoginHandoffRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.LocalDateTime
import java.util.Base64
import java.util.HexFormat

/**
 * Hands a sign-in finished on the Web to the native app.
 *
 * The app opens the Web login in its sign-in browser with `code_challenge = BASE64URL(SHA-256(verifier))`.
 * After the member signs in (Kakao, Naver, or signup) and confirms, the Web spends its own session for a
 * one-time code bound to that challenge and redirects to the app. The app redeems the code with its verifier for a native session.
 * The code lives two minutes, works once, and is useless without the verifier that never left the app.
 */
@Service
class NativeLoginHandoffService(
    private val handoffs: NativeLoginHandoffRepository,
    private val accounts: AccountRepository,
    private val refreshTokens: RefreshTokenService,
    private val jwt: FoundationJwtService,
    private val clock: Clock
) {
    private val random = SecureRandom()

    data class Redeemed(
        val accountId: Long,
        val status: AccountStatus,
        val userType: AccountType,
        val accessToken: String,
        val refreshToken: String
    )

    /**
     * Called by the Web with its own refresh token, not an access token: the Web session is spent
     * ([RefreshTokenService.consumeForHandoff]), so only a live, signed-in browser session can start a
     * native one, and only once. An access token, which stays valid for a while after sign-out, is not
     * enough.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, noRollbackFor = [InvalidRefreshTokenException::class])
    fun create(refreshToken: String?, codeChallenge: String?): String {
        val challenge = codeChallenge?.trim().orEmpty()
        // Checked before the session is spent, so a malformed request costs the member nothing.
        require(CHALLENGE.matches(challenge)) { "code_challenge must be a base64url SHA-256" }
        val account = refreshTokens.consumeForHandoff(refreshToken) {
            // A legacy GENERAL profile must pick Student or General on the Web first; the app has no such screen.
            if (it.status != AccountStatus.ACTIVE || it.userType == AccountType.GENERAL) {
                throw ForbiddenException("Finish signing up before returning to the app")
            }
        }

        val now = LocalDateTime.now(clock)
        handoffs.deleteExpired(now.minus(CLEANUP_AFTER))
        val code = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        handoffs.save(NativeLoginHandoff(hash(code), account.id!!, challenge, now.plus(LIFETIME)))
        return code
    }

    /** Uses the code up first, so a wrong verifier also burns it and cannot be retried. */
    @Transactional(noRollbackFor = [IllegalArgumentException::class])
    fun redeem(code: String?, codeVerifier: String?): Redeemed {
        val value = code?.trim().orEmpty()
        val verifier = codeVerifier?.trim().orEmpty()
        require(value.isNotEmpty() && value.length <= 128) { INVALID }
        require(VERIFIER.matches(verifier)) { INVALID }

        val now = LocalDateTime.now(clock)
        val codeHash = hash(value)
        require(handoffs.consume(codeHash, now) == 1) { INVALID }
        val handoff = handoffs.findById(codeHash).orElseThrow { IllegalArgumentException(INVALID) }
        val expected = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        require(MessageDigest.isEqual(expected.toByteArray(), handoff.codeChallenge.toByteArray())) { INVALID }

        val account = accounts.findById(handoff.accountId).orElseThrow { IllegalArgumentException(INVALID) }
        if (account.status != AccountStatus.ACTIVE || account.userType == AccountType.GENERAL) throw IllegalArgumentException(INVALID)
        return Redeemed(
            accountId = account.id!!,
            status = account.status,
            userType = account.userType,
            accessToken = jwt.generateAccessToken(account.id),
            refreshToken = refreshTokens.issue(account.id!!, SessionClient.NATIVE)
        )
    }

    private fun hash(value: String) =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))

    companion object {
        val LIFETIME: Duration = Duration.ofMinutes(2)
        private val CLEANUP_AFTER: Duration = Duration.ofDays(1)
        private val CHALLENGE = Regex("""^[A-Za-z0-9_-]{43}$""")
        private val VERIFIER = Regex("""^[A-Za-z0-9._~-]{43,128}$""")
        private const val INVALID = "This sign-in link has expired. Sign in again from the app."
    }
}
