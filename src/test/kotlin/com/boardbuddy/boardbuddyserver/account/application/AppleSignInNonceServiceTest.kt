package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AppleSignInStore
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.HexFormat

class AppleSignInNonceServiceTest {
    private val store = mock<AppleSignInStore>()
    private var now = Instant.parse("2026-12-18T00:00:00Z")
    private val clock = object : Clock() {
        override fun getZone(): ZoneId = ZoneId.of("Asia/Seoul")
        override fun withZone(zone: ZoneId?) = this
        override fun instant() = now
    }
    private val service = AppleSignInNonceService(FoundationAuthProperties(), store, clock)

    private fun sha256(value: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    @Test
    fun acceptsTheNonceItselfOrItsHashAsTheClaim() {
        whenever(store.markNonceUsed(any(), any(), any())).thenReturn(true)
        val first = service.issue().nonce
        assertThatCode { service.consume(first, first) }.doesNotThrowAnyException()
        val second = service.issue().nonce
        assertThatCode { service.consume(second, sha256(second)) }.doesNotThrowAnyException()
    }

    @Test
    fun refusesReplayedExpiredForgedAndMismatchedNonces() {
        whenever(store.markNonceUsed(any(), any(), any())).thenReturn(false)
        val nonce = service.issue().nonce
        assertThatThrownBy { service.consume(nonce, nonce) }.hasMessageContaining("already used")

        assertThatThrownBy { service.consume(nonce, "other") }.hasMessageContaining("not issued for this sign-in")
        assertThatThrownBy { service.consume(null, nonce) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { service.consume("abc", "abc") }.hasMessageContaining("invalid")
        val tampered = nonce.substringBefore('.') + "." + "A".repeat(43)
        assertThatThrownBy { service.consume(tampered, tampered) }.hasMessageContaining("invalid")

        now = now.plus(AppleSignInNonceService.LIFETIME)
        assertThatThrownBy { service.consume(nonce, nonce) }.hasMessageContaining("expired")
    }
}
