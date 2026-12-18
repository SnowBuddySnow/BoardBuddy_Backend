package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AppleSignInStore
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.util.Base64
import java.util.HexFormat
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * One-time nonces that bind an Apple identity token to a single BoardBuddy sign-in.
 *
 * Issuing is stateless: the nonce carries its own expiry and an HMAC, so an unauthenticated caller
 * cannot fill the database by asking for nonces. A nonce is written down only when a token bound to
 * it is accepted, and a second use of the same nonce is refused.
 */
@Service
class AppleSignInNonceService(
    authProperties: FoundationAuthProperties,
    private val store: AppleSignInStore,
    private val clock: Clock
) {
    private val random = SecureRandom()
    private val key = SecretKeySpec(
        MessageDigest.getInstance("SHA-256").digest("apple-sign-in-nonce:${authProperties.jwt.secret}".toByteArray()),
        "HmacSHA256"
    )

    data class IssuedNonce(val nonce: String, val expiresAt: Instant)

    fun issue(): IssuedNonce {
        val expiresAt = clock.instant().plus(LIFETIME)
        val payload = ByteBuffer.allocate(RANDOM_BYTES + Long.SIZE_BYTES)
            .put(ByteArray(RANDOM_BYTES).also(random::nextBytes))
            .putLong(expiresAt.epochSecond)
            .array()
        return IssuedNonce("${encode(payload)}.${encode(mac(payload))}", expiresAt)
    }

    /**
     * Accepts [nonce] once if it is ours, unexpired, and matches the token's `nonce` claim. Apple
     * clients either pass the nonce through unchanged or send its SHA-256, so both forms are accepted.
     * Runs in its own transaction so a used nonce stays used even if the sign-in fails afterwards.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun consume(nonce: String?, tokenNonceClaim: String?) {
        val value = nonce?.trim().orEmpty()
        require(value.isNotEmpty() && value.length <= MAX_LENGTH) { "Apple sign-in nonce is required" }
        val parts = value.split('.')
        require(parts.size == 2) { INVALID }
        val payload = decode(parts[0]) ?: throw IllegalArgumentException(INVALID)
        val signature = decode(parts[1]) ?: throw IllegalArgumentException(INVALID)
        require(payload.size == RANDOM_BYTES + Long.SIZE_BYTES && MessageDigest.isEqual(mac(payload), signature)) { INVALID }

        val now = clock.instant()
        val expiresAt = Instant.ofEpochSecond(ByteBuffer.wrap(payload, RANDOM_BYTES, Long.SIZE_BYTES).long)
        require(now.isBefore(expiresAt)) { "Apple sign-in nonce has expired. Try signing in again." }

        val claim = tokenNonceClaim?.trim().orEmpty()
        require(claim == value || claim.equals(sha256Hex(value), ignoreCase = true)) {
            "Apple identity token was not issued for this sign-in"
        }
        val zone = clock.zone
        val recorded = store.markNonceUsed(
            sha256Hex(value),
            LocalDateTime.ofInstant(expiresAt, zone),
            LocalDateTime.ofInstant(now, zone)
        )
        require(recorded) { "This Apple sign-in was already used. Try signing in again." }
    }

    private fun mac(payload: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").apply { init(key) }.doFinal(payload)

    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun decode(text: String): ByteArray? = try {
        Base64.getUrlDecoder().decode(text)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun sha256Hex(value: String) =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)))

    companion object {
        val LIFETIME: Duration = Duration.ofMinutes(10)
        private const val RANDOM_BYTES = 24
        private const val MAX_LENGTH = 128
        private const val INVALID = "Apple sign-in nonce is invalid"
    }
}
