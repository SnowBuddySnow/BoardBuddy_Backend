package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Jwks
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import org.springframework.web.reactive.function.client.ClientResponse
import org.springframework.web.reactive.function.client.WebClient
import reactor.core.publisher.Mono
import java.security.KeyPair
import java.time.Instant
import java.util.Date

class AppleIdentityTokenVerifierTest {

    private val appleKey: KeyPair = Jwts.SIG.RS256.keyPair().build()
    private val otherKey: KeyPair = Jwts.SIG.RS256.keyPair().build()
    private var jwksRequests = 0
    private var jwksAvailable = true
    private var now: Instant = Instant.now()
    private val clock = object : java.time.Clock() {
        override fun getZone() = java.time.ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant() = now
    }

    private val jwks: String by lazy {
        val jwk = Jwks.builder().key(appleKey.public as java.security.interfaces.RSAPublicKey).idFromThumbprint().build()
        """{"keys":[${Jwks.json(jwk)}]}"""
    }
    private val keyId: String by lazy {
        Jwks.builder().key(appleKey.public as java.security.interfaces.RSAPublicKey).idFromThumbprint().build().id
    }

    private fun verifier(audiences: List<String> = listOf("kr.boardbuddy.app")) = AppleIdentityTokenVerifier(
        WebClient.builder().exchangeFunction { request ->
            assertThat(request.url().toString()).isEqualTo("https://appleid.apple.test/auth/keys")
            jwksRequests++
            if (!jwksAvailable) return@exchangeFunction Mono.error(IllegalStateException("connection refused"))
            Mono.just(ClientResponse.create(HttpStatus.OK).header("Content-Type", "application/json").body(jwks).build())
        },
        FoundationAuthProperties.Apple(
            audiences = audiences,
            issuer = "https://appleid.apple.com",
            jwksUri = "https://appleid.apple.test/auth/keys"
        ),
        clock
    )

    private fun token(
        signer: KeyPair = appleKey,
        issuer: String = "https://appleid.apple.com",
        audience: String = "kr.boardbuddy.app",
        expiresAt: Instant? = now.plusSeconds(600),
        claims: Map<String, Any> = mapOf("email" to "relay@privaterelay.appleid.com", "email_verified" to "true")
    ): String = Jwts.builder()
        .header().keyId(keyId).and()
        .issuer(issuer)
        .audience().add(audience).and()
        .subject("001234.abcdef.0987")
        .issuedAt(Date.from(now))
        .apply { if (expiresAt != null) expiration(Date.from(expiresAt)) }
        .claims(claims)
        .signWith(signer.private, Jwts.SIG.RS256)
        .compact()

    @Test
    fun acceptsAValidTokenAndCachesAppleKeys() {
        val verifier = verifier()

        val user = verifier.verify(token())
        verifier.verify(token())

        assertThat(user.provider).isEqualTo(SocialLoginProvider.APPLE)
        assertThat(user.providerUserId).isEqualTo("001234.abcdef.0987")
        assertThat(user.email).isEqualTo("relay@privaterelay.appleid.com")
        assertThat(user.profileImageUrl).isNull()
        assertThat(jwksRequests).isEqualTo(1)
    }

    @Test
    fun dropsUnverifiedEmail() {
        val user = verifier().verify(token(claims = mapOf("email" to "x@example.com", "email_verified" to false)))
        assertThat(user.email).isNull()
    }

    @Test
    fun rejectsForgedExpiredOrMisaddressedTokens() {
        val verifier = verifier()
        listOf(
            token(signer = otherKey),
            token(issuer = "https://evil.example"),
            token(audience = "com.other.app"),
            token(expiresAt = now.minusSeconds(3600)),
            token(expiresAt = null),
            Jwts.builder().header().keyId(keyId).and().issuer("https://appleid.apple.com")
                .audience().add("kr.boardbuddy.app").and().subject("x").expiration(Date.from(now.plusSeconds(600)))
                .signWith(Jwts.SIG.HS256.key().build()).compact(),
            "not-a-jwt"
        ).forEach { forged ->
            assertThatThrownBy { verifier.verify(forged) }.isInstanceOf(IllegalArgumentException::class.java)
        }
    }

    @Test
    fun isDisabledUntilAnAudienceIsConfigured() {
        assertThatThrownBy { verifier(audiences = listOf(" ")).verify(token()) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("not configured")
    }

    @Test
    fun cachedKeysExpireAfterADay() {
        val verifier = verifier()
        verifier.verify(token())
        now = now.plus(java.time.Duration.ofHours(25))
        verifier.verify(token())
        assertThat(jwksRequests).isEqualTo(2)
    }

    @Test
    fun anAppleOutageIsReportedAsUnavailableAndBacksOff() {
        val verifier = verifier()
        jwksAvailable = false

        repeat(3) {
            assertThatThrownBy { verifier.verify(token()) }.isInstanceOf(AppleSignInUnavailableException::class.java)
        }
        assertThat(jwksRequests).isEqualTo(1)

        jwksAvailable = true
        now = now.plusSeconds(31)
        assertThat(verifier.verify(token()).providerUserId).isEqualTo("001234.abcdef.0987")
        assertThat(jwksRequests).isEqualTo(2)
    }
}
