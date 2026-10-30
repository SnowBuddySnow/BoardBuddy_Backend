package com.boardbuddy.boardbuddyserver.common.config

import io.sentry.Hint
import io.sentry.SentryEvent
import io.sentry.protocol.Request
import io.sentry.protocol.User
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame

class GlitchTipConfigurationTest {

    private val callback = GlitchTipConfiguration().glitchTipBeforeSendCallback()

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
    }

    @Test
    fun `drops log-derived events to avoid duplicate error issues`() {
        val event = SentryEvent().apply { logger = "com.boardbuddy.Example" }

        assertNull(callback.execute(event, Hint()))
    }
}
