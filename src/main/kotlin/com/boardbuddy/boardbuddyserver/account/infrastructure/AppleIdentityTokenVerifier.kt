package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import io.jsonwebtoken.Claims
import io.jsonwebtoken.JwtException
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.LocatorAdapter
import io.jsonwebtoken.ProtectedHeader
import io.jsonwebtoken.security.Jwks
import io.jsonwebtoken.security.SecurityException
import org.slf4j.LoggerFactory
import org.springframework.web.reactive.function.client.WebClient
import java.security.Key
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Date

/** A verified identity token: who signed in, for which client ID, and the nonce it was bound to. */
data class AppleIdentity(val user: OAuthProviderUserInfo, val audience: String, val nonce: String?)

/** Apple's signing keys could not be fetched. Mapped to 503 so clients retry instead of treating it as bad input. */
class AppleSignInUnavailableException(message: String) : IllegalStateException(message)

/**
 * Verifies a Sign in with Apple identity token (RS256 JWT) against Apple's published JWKS:
 * signature, algorithm, issuer, audience (the app's bundle ID or web Services ID) and expiry.
 *
 * Keys are cached for [KEY_MAX_AGE] and refreshed when they expire or an unknown `kid` appears.
 * Refreshes are single-flight, rate limited, and back off after a failure so an Apple outage
 * fails fast instead of making every sign-in wait on the network.
 */
class AppleIdentityTokenVerifier(
    private val webClientBuilder: WebClient.Builder,
    private val properties: FoundationAuthProperties.Apple,
    private val clock: Clock = Clock.systemUTC()
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private class KeySet(val keys: Map<String, Key>, val fetchedAt: Instant)

    @Volatile private var keySet = KeySet(emptyMap(), Instant.EPOCH)
    @Volatile private var lastFailureAt: Instant? = null

    fun verify(identityToken: String): OAuthProviderUserInfo = verifyIdentity(identityToken).user

    fun verifyIdentity(identityToken: String): AppleIdentity {
        val audiences = properties.audiences.map(String::trim).filter(String::isNotEmpty).toSet()
        if (audiences.isEmpty()) {
            throw IllegalStateException("Sign in with Apple is not configured")
        }
        val token = identityToken.trim()
        if (token.isEmpty()) throw IllegalArgumentException("Apple identity token is required")

        val claims = try {
            Jwts.parser()
                .keyLocator(object : LocatorAdapter<Key>() {
                    override fun locate(header: ProtectedHeader): Key {
                        if (header.algorithm != "RS256") throw IllegalArgumentException("Apple identity token algorithm is not allowed")
                        return key(header.keyId)
                    }
                })
                .clock { Date.from(clock.instant()) }
                .clockSkewSeconds(60)
                .requireIssuer(properties.issuer)
                .build()
                .parseSignedClaims(token)
                .payload
        } catch (ex: JwtException) {
            throw IllegalArgumentException("Invalid Apple identity token", ex)
        } catch (ex: SecurityException) {
            throw IllegalArgumentException("Invalid Apple identity token", ex)
        }

        if (claims.expiration == null) throw IllegalArgumentException("Apple identity token has no expiry")
        val audience = claims.audience.orEmpty().firstOrNull(audiences::contains)
            ?: throw IllegalArgumentException("Apple identity token audience is not allowed")
        val subject = claims.subject?.takeIf { it.isNotBlank() && it.length <= 120 }
            ?: throw IllegalArgumentException("Apple identity token has no subject")

        val user = OAuthProviderUserInfo(
            provider = SocialLoginProvider.APPLE,
            providerUserId = subject,
            email = verifiedEmail(claims),
            profileImageUrl = null
        )
        return AppleIdentity(user, audience, claims.get("nonce", String::class.java))
    }

    private fun verifiedEmail(claims: Claims): String? {
        val email = claims.get("email", String::class.java)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 150 }
        val verified = when (val value = claims["email_verified"]) {
            is Boolean -> value
            is String -> value.equals("true", ignoreCase = true)
            else -> false
        }
        return email?.takeIf { verified }
    }

    private fun key(keyId: String?): Key {
        if (keyId.isNullOrBlank()) throw IllegalArgumentException("Apple identity token has no key ID")
        val current = keySet
        if (!isExpired(current)) current.keys[keyId]?.let { return it }
        return refreshFor(keyId)[keyId] ?: throw IllegalArgumentException("Apple identity token key is unknown")
    }

    private fun isExpired(set: KeySet) = Duration.between(set.fetchedAt, clock.instant()) >= KEY_MAX_AGE

    /** Single-flight refresh. Callers that waited on the lock reuse the result of the refresh they waited for. */
    @Synchronized
    private fun refreshFor(keyId: String): Map<String, Key> {
        val now = clock.instant()
        val current = keySet
        if (!isExpired(current)) {
            // Another request refreshed while we waited, or the kid is simply unknown and we refreshed recently.
            if (current.keys.containsKey(keyId) || Duration.between(current.fetchedAt, now) < MIN_REFRESH_INTERVAL) {
                return current.keys
            }
        }
        lastFailureAt?.let {
            if (Duration.between(it, now) < FAILURE_BACKOFF) throw AppleSignInUnavailableException(UNAVAILABLE)
        }

        val parsed = try {
            val json = webClientBuilder.build().get().uri(properties.jwksUri)
                .retrieve().bodyToMono(String::class.java)
                .block(FETCH_TIMEOUT)
                ?: throw IllegalStateException("empty JWKS response")
            Jwks.setParser().build().parse(json).getKeys()
                .mapNotNull { jwk -> jwk.id?.let { it to jwk.toKey() as Key } }
                .toMap()
                .ifEmpty { throw IllegalStateException("JWKS has no keys") }
        } catch (ex: RuntimeException) {
            lastFailureAt = now
            log.warn("Apple JWKS fetch failed: {}", ex.javaClass.simpleName)
            throw AppleSignInUnavailableException(UNAVAILABLE)
        }
        lastFailureAt = null
        keySet = KeySet(parsed, now)
        return parsed
    }

    private companion object {
        const val UNAVAILABLE = "Apple sign-in keys are temporarily unavailable"
        val KEY_MAX_AGE: Duration = Duration.ofHours(24)
        val MIN_REFRESH_INTERVAL: Duration = Duration.ofMinutes(5)
        val FAILURE_BACKOFF: Duration = Duration.ofSeconds(30)
        val FETCH_TIMEOUT: Duration = Duration.ofSeconds(5)
    }
}
