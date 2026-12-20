package com.boardbuddy.boardbuddyserver.common.config

import io.sentry.Breadcrumb
import io.sentry.Hint
import io.sentry.JsonObjectWriter
import io.sentry.NoOpLogger
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.protocol.Mechanism
import io.sentry.protocol.Message
import io.sentry.protocol.OperatingSystem
import io.sentry.protocol.Request
import io.sentry.protocol.Response
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryRuntime
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import io.sentry.protocol.SentryThread
import io.sentry.protocol.User
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.slf4j.MDC
import java.io.StringWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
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
    fun `strips all unapproved metadata including tags, transaction, fingerprints, serverName, dist, mechanism metadata, frame context, and PII`() {
        val validUuid = "550e8400-e29b-41d4-a716-446655440000"
        MDC.put(GlitchTipConfiguration.REQUEST_ID_KEY, validUuid)

        val frame = SentryStackFrame().apply {
            module = "com.boardbuddy.boardbuddyserver.reservation.ReservationService"
            function = "createReservation"
            filename = "ReservationService.kt"
            absPath = "/Users/AliceKey/App.kt"
            rawFunction = "rawSecretFunction"
            lineno = 88
            colno = 14
            isInApp = true
            vars = mapOf("phone" to "010-1234-5678", "guestName" to "홍길동")
            contextLine = "val secret = \"frame-context-secret\""
            preContext = listOf("val pre = \"pre-context-secret\"")
            postContext = listOf("val post = \"post-context-secret\"")
        }
        val exception = SentryException().apply {
            type = "IllegalStateException"
            module = "java.lang"
            value = "Booking failed for rider@example.com / 070-0000-0000 / 010-9999-8888 / 홍길동 / inviteToken=inv-secret-999"
            mechanism = Mechanism().apply {
                type = "SpringWebMvc"
                isHandled = false
                description = "Mechanism description leaking mechanism-desc@example.com"
                helpLink = "https://internal.example.test/secret-help"
                data = mapOf("invite" to "mech-data-secret")
                meta = mapOf("signal" to mapOf("secret" to "mech-meta-secret"))
            }
            stacktrace = SentryStackTrace(listOf(frame)).apply {
                registers = mapOf("r0" to "registerSecret")
            }
        }
        val cause = SentryException().apply {
            type = "DataIntegrityViolationException"
            module = "org.springframework.dao"
            value = "Duplicate entry 'secret@boardbuddy.kr' for key 'users.email'"
        }

        val event = SentryEvent().apply {
            level = SentryLevel.ERROR
            environment = "staging"
            release = "boardbuddy-backend@1.2.0"
            platform = "java"
            setTag("email", "upstream-tag@example.com")
            setTag("user_phone", "010-7777-8888")
            setTag(GlitchTipConfiguration.REQUEST_ID_KEY, "forged-upstream-id")
            transaction = "GET /api/season-house-invitations/txn-token-secret/preview"
            fingerprints = listOf("fp-secret-user@example.com", "fp-booking-token")
            serverName = "internal-prod-host-01.vpc.local"
            dist = "dist-secret-tag"
            setModules(mapOf("app" to "moduleSecret"))
            threads = listOf(
                SentryThread().apply {
                    id = 7L
                    name = "rider@example.test"
                }
            )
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
            contexts.setRuntime(SentryRuntime().apply {
                name = "JVM"
                version = "25"
                rawDescription = "runtime-raw-secret"
            })
            contexts.setOperatingSystem(OperatingSystem().apply {
                name = "Linux"
                version = "6.8"
                kernelVersion = "kernel-secret-info"
                rawDescription = "os-raw-secret"
            })
            contexts.setResponse(Response().apply { headers = mapOf("Set-Cookie" to "session=secret") })
            contexts["custom_sensitive"] = mapOf("phone" to "010-9999-8888")
        }

        val sanitized = callback.execute(event, Hint())

        assertNotNull(sanitized)
        assertNotSame(event, sanitized)
        assertEquals(event.eventId, sanitized.eventId)
        assertEquals(event.timestamp, sanitized.timestamp)
        assertEquals(SentryLevel.ERROR, sanitized.level)
        assertEquals("staging", sanitized.environment)
        assertEquals("boardbuddy-backend@1.2.0", sanitized.release)
        assertEquals("java", sanitized.platform)
        assertNull(sanitized.threads)
        assertNull(sanitized.getModule("app"))
        assertNull(sanitized.transaction)
        assertNull(sanitized.fingerprints)
        assertNull(sanitized.serverName)
        assertNull(sanitized.dist)
        assertNull(sanitized.user)
        assertNull(sanitized.request)
        assertNull(sanitized.breadcrumbs)
        assertNull(sanitized.message)
        assertNull(sanitized.extras)
        assertEquals(mapOf(GlitchTipConfiguration.REQUEST_ID_KEY to validUuid), sanitized.tags)

        // Preserve only safe runtime and OS name/version, stripping extra runtime/OS metadata and other contexts.
        assertEquals("JVM", sanitized.contexts.runtime?.name)
        assertEquals("25", sanitized.contexts.runtime?.version)
        assertNull(sanitized.contexts.runtime?.rawDescription)
        assertEquals("Linux", sanitized.contexts.operatingSystem?.name)
        assertEquals("6.8", sanitized.contexts.operatingSystem?.version)
        assertNull(sanitized.contexts.operatingSystem?.kernelVersion)
        assertNull(sanitized.contexts.operatingSystem?.rawDescription)
        assertNull(sanitized.contexts.response)
        assertNull(sanitized.contexts["custom_sensitive"])

        // Preserve exception type, module, mechanism type/handled, and frame location while stripping sensitive data.
        val sanitizedExceptions = sanitized.exceptions
        assertNotNull(sanitizedExceptions)
        assertEquals(2, sanitizedExceptions.size)
        assertEquals("IllegalStateException", sanitizedExceptions[0].type)
        assertEquals("java.lang", sanitizedExceptions[0].module)
        assertEquals(GlitchTipConfiguration.REDACTED_EXCEPTION_VALUE, sanitizedExceptions[0].value)

        val sanitizedMechanism = sanitizedExceptions[0].mechanism
        assertNotNull(sanitizedMechanism)
        assertEquals("SpringWebMvc", sanitizedMechanism.type)
        assertEquals(false, sanitizedMechanism.isHandled)
        assertNull(sanitizedMechanism.description)
        assertNull(sanitizedMechanism.helpLink)
        assertNull(sanitizedMechanism.data)
        assertNull(sanitizedMechanism.meta)

        val sanitizedStacktrace = sanitizedExceptions[0].stacktrace
        assertNotNull(sanitizedStacktrace)
        assertNull(sanitizedStacktrace.registers)
        val sanitizedFrame = sanitizedStacktrace.frames?.single()
        assertNotNull(sanitizedFrame)
        assertEquals("com.boardbuddy.boardbuddyserver.reservation.ReservationService", sanitizedFrame.module)
        assertEquals("ReservationService.kt", sanitizedFrame.filename)
        assertEquals("createReservation", sanitizedFrame.function)
        assertEquals(88, sanitizedFrame.lineno)
        assertEquals(14, sanitizedFrame.colno)
        assertEquals(true, sanitizedFrame.isInApp)
        assertNull(sanitizedFrame.absPath)
        assertNull(sanitizedFrame.rawFunction)
        assertNull(sanitizedFrame.vars)
        assertNull(sanitizedFrame.contextLine)
        assertNull(sanitizedFrame.preContext)
        assertNull(sanitizedFrame.postContext)

        assertEquals("DataIntegrityViolationException", sanitizedExceptions[1].type)
        assertEquals(GlitchTipConfiguration.REDACTED_EXCEPTION_VALUE, sanitizedExceptions[1].value)

        // Verify serialized JSON contains none of the upstream tags, threads, modules, abs_path, registers, or PII.
        val serialized = serializeEvent(sanitized)
        val forbiddenFragments = listOf(
            "upstream-tag@example.com",
            "010-7777-8888",
            "forged-upstream-id",
            "txn-token-secret",
            "fp-secret-user@example.com",
            "fp-booking-token",
            "internal-prod-host-01.vpc.local",
            "dist-secret-tag",
            "mechanism-desc@example.com",
            "secret-help",
            "mech-data-secret",
            "mech-meta-secret",
            "frame-context-secret",
            "pre-context-secret",
            "post-context-secret",
            "runtime-raw-secret",
            "kernel-secret-info",
            "os-raw-secret",
            "rider@example.com",
            "rider@example.test",
            "AliceKey",
            "/Users/AliceKey/App.kt",
            "rawSecretFunction",
            "registerSecret",
            "moduleSecret",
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
    fun `attaches requestId tag only for strict lowercase 36-char UUIDs and strips all pre-existing tags`() {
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
                setTag("email", "upstream@example.com")
            }
            val sanitized = callback.execute(event, Hint())
            assertNull(
                sanitized?.getTag(GlitchTipConfiguration.REQUEST_ID_KEY),
                "Expected no requestId tag for MDC value '$invalid'",
            )
            assertNull(sanitized?.getTag("email"))
            assertNull(sanitized?.tags)
        }

        val canonical = "123e4567-e89b-12d3-a456-426614174000"
        MDC.put(GlitchTipConfiguration.REQUEST_ID_KEY, canonical)
        val sanitized = callback.execute(SentryEvent().apply { setTag("extra", "drop-me") }, Hint())
        assertEquals(mapOf(GlitchTipConfiguration.REQUEST_ID_KEY to canonical), sanitized?.tags)
    }
}
