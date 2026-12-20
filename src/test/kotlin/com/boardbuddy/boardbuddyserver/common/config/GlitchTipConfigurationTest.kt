package com.boardbuddy.boardbuddyserver.common.config

import io.sentry.Breadcrumb
import io.sentry.Hint
import io.sentry.JsonObjectWriter
import io.sentry.NoOpLogger
import io.sentry.SentryEvent
import io.sentry.protocol.Message
import io.sentry.protocol.OperatingSystem
import io.sentry.protocol.Request
import io.sentry.protocol.Response
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryRuntime
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import io.sentry.protocol.User
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.slf4j.MDC
import java.io.StringWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class GlitchTipConfigurationTest {

    private val callback = GlitchTipConfiguration().glitchTipBeforeSendCallback()

    @BeforeEach
    @AfterEach
    fun clearMdc() {
        MDC.remove(GlitchTipConfiguration.REQUEST_ID_KEY)
    }

    private fun serializeEvent(event: SentryEvent): String {
        val stringWriter = StringWriter()
        val writer = JsonObjectWriter(stringWriter, 100)
        event.serialize(writer, NoOpLogger.getInstance())
        return stringWriter.toString()
    }

    @Test
    fun `scrubs PII from exception messages, breadcrumbs, extras, user, request, message, and non-runtime contexts`() {
        val validUuid = "550e8400-e29b-41d4-a716-446655440000"
        MDC.put(GlitchTipConfiguration.REQUEST_ID_KEY, validUuid)

        val frame = SentryStackFrame().apply {
            module = "com.boardbuddy.boardbuddyserver.reservation.ReservationService"
            function = "createReservation"
            filename = "ReservationService.kt"
            lineno = 88
            isInApp = true
            vars = mapOf("phone" to "010-1234-5678", "guestName" to "홍길동")
        }
        val exception = SentryException().apply {
            type = "IllegalStateException"
            module = "java.lang"
            value = "Booking failed for rider@example.com / 070-0000-0000 / 010-9999-8888 / 홍길동 / inviteToken=inv-secret-999"
            stacktrace = SentryStackTrace(listOf(frame))
        }
        val cause = SentryException().apply {
            type = "DataIntegrityViolationException"
            module = "org.springframework.dao"
            value = "Duplicate entry 'secret@boardbuddy.kr' for key 'users.email'"
        }

        val event = SentryEvent().apply {
            user = User().apply {
                id = "42"
                email = "tester@example.com"
                ipAddress = "203.0.113.10"
            }
            request = Request().apply {
                url = "https://api.boardbuddy.kr/api/season-house-invitations/inv-secret-999/preview?code=abc"
                headers = mapOf("Authorization" to "Bearer secret-jwt")
            }
            message = Message().apply {
                formatted = "Raw message with rider@example.com and 070-0000-0000"
                message = "Raw template with 홍길동"
            }
            addBreadcrumb(Breadcrumb().apply {
                category = "http"
                message = "GET /api/users/me?phone=010-1234-5678"
                setData("email", "rider@example.com")
            })
            setExtra("sqlParams", "홍길동 / 070-0000-0000 / inv-secret-999")
            exceptions = listOf(exception, cause)
            contexts.setRuntime(SentryRuntime().apply { name = "JVM"; version = "25" })
            contexts.setOperatingSystem(OperatingSystem().apply { name = "Linux" })
            contexts.setResponse(Response().apply { headers = mapOf("Set-Cookie" to "session=secret") })
            contexts["custom_sensitive"] = mapOf("phone" to "010-9999-8888")
        }

        val sanitized = callback.execute(event, Hint())

        assertSame(event, sanitized)
        assertNotNull(sanitized)
        assertNull(sanitized.user)
        assertNull(sanitized.request)
        assertNull(sanitized.breadcrumbs)
        assertNull(sanitized.message)
        assertNull(sanitized.extras)
        assertEquals(validUuid, sanitized.getTag(GlitchTipConfiguration.REQUEST_ID_KEY))

        // Preserve runtime and OS contexts, strip response and custom contexts.
        assertEquals("JVM", sanitized.contexts.runtime?.name)
        assertEquals("Linux", sanitized.contexts.operatingSystem?.name)
        assertNull(sanitized.contexts.response)
        assertNull(sanitized.contexts["custom_sensitive"])

        // Preserve exception type, module, and in-app stacktrace while redacting exception messages & frame vars.
        val sanitizedExceptions = sanitized.exceptions
        assertNotNull(sanitizedExceptions)
        assertEquals(2, sanitizedExceptions.size)
        assertEquals("IllegalStateException", sanitizedExceptions[0].type)
        assertEquals("java.lang", sanitizedExceptions[0].module)
        assertEquals(GlitchTipConfiguration.REDACTED_EXCEPTION_VALUE, sanitizedExceptions[0].value)
        assertEquals(1, sanitizedExceptions[0].stacktrace?.frames?.size)
        assertEquals("createReservation", sanitizedExceptions[0].stacktrace?.frames?.first()?.function)
        assertEquals(true, sanitizedExceptions[0].stacktrace?.frames?.first()?.isInApp)
        assertNull(sanitizedExceptions[0].stacktrace?.frames?.first()?.vars)
        assertEquals("DataIntegrityViolationException", sanitizedExceptions[1].type)
        assertEquals(GlitchTipConfiguration.REDACTED_EXCEPTION_VALUE, sanitizedExceptions[1].value)

        // Verify serialized JSON contains none of the synthetic PII values.
        val serialized = serializeEvent(sanitized)
        val forbiddenFragments = listOf(
            "rider@example.com",
            "tester@example.com",
            "secret@boardbuddy.kr",
            "070-0000-0000",
            "010-1234-5678",
            "010-9999-8888",
            "홍길동",
            "inv-secret-999",
            "secret-jwt",
            "session=secret",
            "203.0.113.10",
        )
        for (fragment in forbiddenFragments) {
            assertFalse(serialized.contains(fragment), "Serialized event must not contain '$fragment': $serialized")
        }
        assertTrue(serialized.contains(GlitchTipConfiguration.REDACTED_EXCEPTION_VALUE))
        assertTrue(serialized.contains(validUuid))
    }

    @Test
    fun `drops log-derived events to avoid duplicate error issues`() {
        MDC.put(GlitchTipConfiguration.REQUEST_ID_KEY, "550e8400-e29b-41d4-a716-446655440000")
        val event = SentryEvent().apply { logger = "com.boardbuddy.Example" }

        assertNull(callback.execute(event, Hint()))
    }

    @Test
    fun `attaches requestId tag only for strict lowercase 36-char UUIDs and strips forged values`() {
        val invalidMdcValues = listOf(
            null,
            "",
            "   ",
            "req-abc-123",
            "rider@example.com",
            "010-1234-5678",
            "550E8400-E29B-41D4-A716-446655440000", // uppercase not normalized
            " 550e8400-e29b-41d4-a716-446655440000 ",
            "550e8400-e29b-41d4-a716-446655440000-extra",
        )

        for (invalid in invalidMdcValues) {
            if (invalid == null) {
                MDC.remove(GlitchTipConfiguration.REQUEST_ID_KEY)
            } else {
                MDC.put(GlitchTipConfiguration.REQUEST_ID_KEY, invalid)
            }
            val event = SentryEvent().apply {
                setTag(GlitchTipConfiguration.REQUEST_ID_KEY, "pre-existing-forged-tag")
            }
            val sanitized = callback.execute(event, Hint())
            assertNull(
                sanitized?.getTag(GlitchTipConfiguration.REQUEST_ID_KEY),
                "Expected no requestId tag for MDC value '$invalid'",
            )
        }

        val canonical = "123e4567-e89b-12d3-a456-426614174000"
        MDC.put(GlitchTipConfiguration.REQUEST_ID_KEY, canonical)
        val sanitized = callback.execute(SentryEvent(), Hint())
        assertEquals(canonical, sanitized?.getTag(GlitchTipConfiguration.REQUEST_ID_KEY))
    }
}
