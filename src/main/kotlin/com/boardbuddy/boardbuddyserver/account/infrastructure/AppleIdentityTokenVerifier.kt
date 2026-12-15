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

/**
 * Verifies a Sign in with Apple identity token (RS256 JWT) against Apple's published JWKS:
 * signature, issuer, audience (the app's bundle ID or web Services ID) and expiry.
 * Keys are cached and refreshed when an unknown `kid` appears.
 */
class AppleIdentityTokenVerifier(
    private val webClientBuilder: WebClient.Builder,
    private val properties: FoundationAuthProperties.Apple,
    private val clock: Clock = Clock.systemUTC()
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile private var keys: Map<String, Key> = emptyMap()
    @Volatile private var keysFetchedAt: Instant = Instant.EPOCH

    fun verify(identityToken: String): OAuthProviderUserInfo {
        val audiences = properties.audiences.map(String::trim).filter(String::isNotEmpty).toSet()
        if (audiences.isEmpty()) {
            throw IllegalStateException("Sign in with Apple is not configured")
        }
        val token = identityToken.trim()
        if (token.isEmpty()) throw IllegalArgumentException("Apple identity token is required")

        val claims = try {
            Jwts.parser()
                .keyLocator(object : LocatorAdapter<Key>() {
                    override fun locate(header: ProtectedHeader): Key = key(header.keyId)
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

        if (claims.audience.orEmpty().none(audiences::contains)) {
            throw IllegalArgumentException("Apple identity token audience is not allowed")
        }
        val subject = claims.subject?.takeIf { it.isNotBlank() && it.length <= 120 }
            ?: throw IllegalArgumentException("Apple identity token has no subject")

        return OAuthProviderUserInfo(
            provider = SocialLoginProvider.APPLE,
            providerUserId = subject,
            email = verifiedEmail(claims),
            profileImageUrl = null
        )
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
        keys[keyId]?.let { return it }
        // Unknown kid: Apple rotated keys. Refetch at most once per minimum interval.
        if (Duration.between(keysFetchedAt, clock.instant()) >= MIN_REFRESH_INTERVAL || keys.isEmpty()) {
            refreshKeys()
        }
        return keys[keyId] ?: throw IllegalArgumentException("Apple identity token key is unknown")
    }

    @Synchronized
    private fun refreshKeys() {
        val json = try {
            webClientBuilder.build().get().uri(properties.jwksUri)
                .retrieve().bodyToMono(String::class.java)
                .block(Duration.ofSeconds(5))
        } catch (ex: RuntimeException) {
            log.warn("Apple JWKS fetch failed: {}", ex.javaClass.simpleName)
            throw IllegalStateException("Apple sign-in keys are temporarily unavailable")
        } ?: throw IllegalStateException("Apple sign-in keys are temporarily unavailable")

        val parsed = Jwks.setParser().build().parse(json).getKeys()
            .mapNotNull { jwk -> jwk.id?.let { it to jwk.toKey() as Key } }
            .toMap()
        keys = parsed
        keysFetchedAt = clock.instant()
    }

    private companion object {
        val MIN_REFRESH_INTERVAL: Duration = Duration.ofMinutes(5)
    }
}
