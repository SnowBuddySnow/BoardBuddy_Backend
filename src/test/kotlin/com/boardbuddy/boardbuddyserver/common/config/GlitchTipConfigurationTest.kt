package com.boardbuddy.boardbuddyserver.common.config

import io.sentry.Hint
import io.sentry.SentryEvent
import io.sentry.protocol.Request
import io.sentry.protocol.User
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.slf4j.MDC
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class GlitchTipConfigurationTest {

    private val callback = GlitchTipConfiguration().glitchTipBeforeSendCallback()

    @BeforeEach
    @AfterEach
    fun clearMdc() {
        MDC.remove(GlitchTipConfiguration.REQUEST_ID_KEY)
    }

    @Test
    fun `removes user and request data from exception events`() {
        val event = SentryEvent(RuntimeException("boom")).apply {
            user = User().apply { email = "tester@example.com" }
            request = Request().apply { url = "https://api.boardbuddy.kr/private?token=secret" }
        }

        val sanitized = callback.execute(event, Hint())

        assertSame(event, sanitized)
        assertNull(sanitized?.user)
        assertNull(sanitized?.request)
        assertNull(sanitized?.getTag(GlitchTipConfiguration.REQUEST_ID_KEY))
    }

    @Test
    fun `drops log-derived events to avoid duplicate error issues`() {
        MDC.put(GlitchTipConfiguration.REQUEST_ID_KEY, "req-12345")
        val event = SentryEvent().apply { logger = "com.boardbuddy.Example" }

        assertNull(callback.execute(event, Hint()))
    }

    @Test
    fun `attaches trimmed and bounded requestId tag from MDC`() {
        MDC.put(GlitchTipConfiguration.REQUEST_ID_KEY, "  req-abc-123\r\n  ")
        val event = SentryEvent(RuntimeException("boom")).apply {
            user = User().apply { id = "42" }
            request = Request().apply { url = "https://api-stg.boardbuddy.kr/api/users/me" }
        }

        val sanitized = callback.execute(event, Hint())

        assertSame(event, sanitized)
        assertEquals("req-abc-123", sanitized?.getTag(GlitchTipConfiguration.REQUEST_ID_KEY))
        assertNull(sanitized?.user)
        assertNull(sanitized?.request)

        val overlong = "a".repeat(GlitchTipConfiguration.MAX_REQUEST_ID_LENGTH + 20)
        MDC.put(GlitchTipConfiguration.REQUEST_ID_KEY, overlong)
        val boundedEvent = SentryEvent(RuntimeException("boom-2"))
        val boundedSanitized = callback.execute(boundedEvent, Hint())

        assertEquals(
            "a".repeat(GlitchTipConfiguration.MAX_REQUEST_ID_LENGTH),
            boundedSanitized?.getTag(GlitchTipConfiguration.REQUEST_ID_KEY),
        )
    }

    @Test
    fun `omits requestId tag when MDC requestId is absent or blank`() {
        val withoutMdc = callback.execute(SentryEvent(RuntimeException("no-mdc")), Hint())
        assertNull(withoutMdc?.getTag(GlitchTipConfiguration.REQUEST_ID_KEY))

        MDC.put(GlitchTipConfiguration.REQUEST_ID_KEY, "   \t\n  ")
        val withBlankMdc = callback.execute(SentryEvent(RuntimeException("blank-mdc")), Hint())
        assertNull(withBlankMdc?.getTag(GlitchTipConfiguration.REQUEST_ID_KEY))
    }
}
