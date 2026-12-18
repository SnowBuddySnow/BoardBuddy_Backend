package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.common.exception.JwtTokenExpiredException
import io.jsonwebtoken.Claims
import io.jsonwebtoken.ExpiredJwtException
import io.jsonwebtoken.JwtException
import io.jsonwebtoken.Jwts
import io.jsonwebtoken.security.Keys
import org.springframework.stereotype.Service
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Date
import java.util.UUID
import javax.crypto.SecretKey

@Service
class FoundationJwtService(private val authProperties: FoundationAuthProperties) {

    private val signingKey: SecretKey = Keys.hmacShaKeyFor(authProperties.jwt.secret!!.toByteArray(StandardCharsets.UTF_8))
    // JwtParser is immutable/thread-safe. Build once before concurrent HTTP requests;
    // rebuilding per request races JJWT 0.12.3's shared ServiceLoader initialization.
    private val parser = Jwts.parser().verifyWith(signingKey).build()

    fun generateAccessToken(accountId: Long?): String {
        return generateToken(accountId, "access", authProperties.jwt.accessTokenExpiration)
    }

    fun generateRefreshToken(accountId: Long?, expirationMillis: Long = authProperties.jwt.refreshTokenExpiration): String {
        return generateToken(accountId, "refresh", expirationMillis)
    }

    private fun generateToken(accountId: Long?, type: String, expirationMillis: Long): String {
        val now = Instant.now()
        val expiresAt = now.plusMillis(expirationMillis)

        return Jwts.builder()
            .id(UUID.randomUUID().toString())
            .subject(accountId.toString())
            .claim("type", type)
            .issuedAt(Date.from(now))
            .expiration(Date.from(expiresAt))
            .signWith(signingKey)
            .compact()
    }

    fun getAccountId(token: String): Long {
        return parse(token).subject.toLong()
    }

    fun getExpiration(token: String): Instant = parse(token).expiration.toInstant()

    fun isAccessToken(token: String): Boolean {
        return "access" == parse(token).get("type", String::class.java)
    }

    fun isRefreshToken(token: String): Boolean {
        return "refresh" == parse(token).get("type", String::class.java)
    }

    private fun parse(token: String): Claims {
        return try {
            parser.parseSignedClaims(token).payload
        } catch (ex: ExpiredJwtException) {
            throw JwtTokenExpiredException("Expired JWT token", ex)
        } catch (ex: JwtException) {
            throw IllegalArgumentException("Invalid JWT token", ex)
        } catch (ex: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid JWT token", ex)
        }
    }

}
