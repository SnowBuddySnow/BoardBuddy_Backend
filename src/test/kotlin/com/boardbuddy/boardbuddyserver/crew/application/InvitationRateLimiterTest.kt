package com.boardbuddy.boardbuddyserver.crew.application

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class InvitationRateLimiterTest {
    private class MutableClock(var time: Instant = Instant.parse("2026-11-13T00:00:00Z")) : Clock() {
        override fun instant(): Instant = time
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
    }
    @Test fun `limits retries independently and expires without retaining an unbounded key set`() {
        val clock = MutableClock(); val limiter = InvitationRateLimiter(clock)
        repeat(2) { limiter.check("account:1", 2) }
        assertThatThrownBy { limiter.check("account:1", 2) }.isInstanceOf(InvitationRateLimitException::class.java)
        limiter.check("account:2", 2)
        clock.time = clock.time.plusSeconds(61)
        limiter.check("account:1", 2)
        repeat(9999) { limiter.check("peer:$it", 1) }
        assertThatThrownBy { limiter.check("peer:overflow", 1) }.isInstanceOf(InvitationRateLimitException::class.java)
        clock.time = clock.time.plusSeconds(61)
        limiter.check("peer:new-window", 1)
    }
    @Test fun `retry after describes the remaining issuing window`() {
        val clock = MutableClock(); val limiter = InvitationRateLimiter(clock)
        limiter.check("issuer", 1, 3600)
        clock.time = clock.time.plusSeconds(1)
        try { limiter.check("issuer", 1, 3600); error("Expected rate limit") }
        catch (failure: InvitationRateLimitException) { assertThat(failure.retryAfterSeconds).isEqualTo(3599) }
    }
}
