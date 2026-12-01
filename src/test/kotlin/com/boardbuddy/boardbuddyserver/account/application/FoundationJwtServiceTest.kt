package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.common.exception.JwtTokenExpiredException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class FoundationJwtServiceTest {

    private fun service(
        secret: String = "boardbuddy-test-jwt-secret-key-with-sufficient-length-32-bytes",
        accessExpiration: Long = 3_600_000L,
        refreshExpiration: Long = 604_800_000L
    ): FoundationJwtService {
        val properties = FoundationAuthProperties(
            jwt = FoundationAuthProperties.Jwt(
                secret = secret,
                accessTokenExpiration = accessExpiration,
                refreshTokenExpiration = refreshExpiration
            )
        )
        return FoundationJwtService(properties)
    }

    @Test
    fun generatesUniqueTokensParsesClaimsAndExposesExpiration() {
        val jwtService = service()
        val before = Instant.now().minusSeconds(2)

        val accessToken1 = jwtService.generateAccessToken(42L)
        val accessToken2 = jwtService.generateAccessToken(42L)
        val refreshToken = jwtService.generateRefreshToken(42L)

        assertThat(accessToken1).isNotEqualTo(accessToken2)
        assertThat(jwtService.getAccountId(accessToken1)).isEqualTo(42L)
        assertThat(jwtService.isAccessToken(accessToken1)).isTrue()
        assertThat(jwtService.isRefreshToken(accessToken1)).isFalse()
        assertThat(jwtService.getExpiration(accessToken1)).isAfter(before.plusSeconds(3500))

        assertThat(jwtService.getAccountId(refreshToken)).isEqualTo(42L)
        assertThat(jwtService.isRefreshToken(refreshToken)).isTrue()
        assertThat(jwtService.isAccessToken(refreshToken)).isFalse()
        assertThat(jwtService.getExpiration(refreshToken)).isAfter(jwtService.getExpiration(accessToken1))
    }

    @Test
    fun throwsJwtTokenExpiredExceptionWhenTokenIsExpired() {
        val expiredService = service(accessExpiration = -5_000L)
        val expiredToken = expiredService.generateAccessToken(7L)

        assertThatThrownBy { expiredService.getAccountId(expiredToken) }
            .isInstanceOf(JwtTokenExpiredException::class.java)
            .hasMessageContaining("Expired JWT token")

        assertThatThrownBy { expiredService.getExpiration(expiredToken) }
            .isInstanceOf(JwtTokenExpiredException::class.java)
    }

    @Test
    fun rejectsMalformedAndDifferentlySignedTokens() {
        val issuer = service(secret = "issuer-secret-key-that-is-definitely-at-least-32-bytes-long")
        val verifier = service(secret = "verifier-secret-key-that-is-completely-different-32-bytes")
        val foreignToken = issuer.generateAccessToken(99L)

        assertThatThrownBy { verifier.getAccountId(foreignToken) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Invalid JWT token")

        assertThatThrownBy { verifier.isAccessToken("not.a.valid.jwt") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Invalid JWT token")

        assertThatThrownBy { verifier.isRefreshToken("") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Invalid JWT token")
    }
    @Test
    fun sharedParserValidatesConcurrentRequestsWithoutProviderInitializationRaces() {
        val jwt = service()
        val token = jwt.generateAccessToken(42L)
        val start = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        try {
            val requests = (1..64).map {
                pool.submit<Boolean> {
                    start.await()
                    jwt.isAccessToken(token) && !jwt.isRefreshToken(token) && jwt.getAccountId(token) == 42L
                }
            }
            start.countDown()
            requests.forEach { assertThat(it.get(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue() }
        } finally {
            pool.shutdownNow()
        }
    }

}
