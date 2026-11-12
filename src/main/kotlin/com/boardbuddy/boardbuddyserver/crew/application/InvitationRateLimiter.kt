package com.boardbuddy.boardbuddyserver.crew.application

import org.springframework.stereotype.Component
import java.time.Clock

class InvitationRateLimitException(val retryAfterSeconds: Long = 60) : RuntimeException("Too many invitation requests. Try again later.")

/** Bounded, ephemeral per-instance limiter; never key it by an invitation credential. */
@Component
class InvitationRateLimiter(private val clock: Clock) {
    private data class Window(val expiresAt: Long, var count: Int)
    private val windows = LinkedHashMap<String, Window>()
    @Synchronized fun check(key: String, limit: Int, seconds: Long = 60) {
        val now = clock.millis()
        val current = windows[key]
        if (current != null && current.expiresAt > now) {
            if (current.count >= limit) throw InvitationRateLimitException(((current.expiresAt - now + 999) / 1000).coerceAtLeast(1))
            current.count++
            return
        }
        if (windows.size >= 10_000) windows.entries.removeIf { it.value.expiresAt <= now }
        if (windows.size >= 10_000 && current == null) throw InvitationRateLimitException()
        windows[key] = Window(now + seconds * 1000, 1)
    }
}
