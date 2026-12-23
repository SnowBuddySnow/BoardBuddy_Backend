package com.boardbuddy.boardbuddyserver.common.logging

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.LoggingEvent
import ch.qos.logback.core.ConsoleAppender
import ch.qos.logback.core.status.Status
import com.boardbuddy.boardbuddyserver.common.filter.RequestIdFilter
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.boot.logging.LogFile
import org.springframework.boot.logging.LoggingInitializationContext
import org.springframework.boot.logging.logback.LogbackLoggingSystem
import org.springframework.mock.env.MockEnvironment
import tools.jackson.databind.ObjectMapper
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

class StructuredLoggingConfigurationTest {

    private val loggingSystem = LogbackLoggingSystem(javaClass.classLoader)
    private val objectMapper = ObjectMapper()

    @AfterEach
    fun restoreDefaultLogging() {
        MDC.clear()
        loggingSystem.cleanUp()
        loggingSystem.initialize(LoggingInitializationContext(MockEnvironment()), null, null)
    }

    @Test
    fun `local logback-spring configuration loads cleanly and emits requestId MDC without creating a log file`() {
        val env = MockEnvironment()
            .withProperty("sentry.environment", "local")
            .withProperty("boardbuddy.build.revision", "local-dev")

        val context = initializeLogging(env)
        val errorsAndWarnings = context.statusManager.copyOfStatusList.filter { it.level >= Status.WARN }
        assertTrue(errorsAndWarnings.isEmpty(), "Expected no Logback warnings/errors, found: $errorsAndWarnings")

        val root = context.getLogger(Logger.ROOT_LOGGER_NAME)
        val consoleAppender = root.getAppender("CONSOLE") as ConsoleAppender
        val fileAppender = root.getAppender("FILE") as OptionalRollingFileAppender
        val encoder = consoleAppender.encoder as BoardBuddyLogEncoder

        assertFalse(encoder.isStructuredMode)
        assertFalse(fileAppender.isStarted, "FILE appender should remain inactive when logging.file.name is unset")

        MDC.put(RequestIdFilter.MDC_KEY, "req-local-123")
        val event = LoggingEvent(
            Logger.FQCN,
            context.getLogger("com.boardbuddy.boardbuddyserver.common.filter.HttpAccessLogFilter"),
            Level.INFO,
            "http_access method=GET path=/api/events status=200 durationMs=11 requestId=req-local-123",
            null,
            null
        ).apply { prepareForDeferredProcessing() }

        val encoded = String(encoder.encode(event), StandardCharsets.UTF_8)
        assertTrue(encoded.contains("[req-local-123]"), "Expected readable log line to include [requestId], got: $encoded")
        assertTrue(encoded.contains("http_access method=GET path=/api/events status=200"))
    }

    @Test
    fun `staging logback-spring configuration emits single-line JSON to console and rolling file`(@TempDir tempDir: Path) {
        val logFilePath = tempDir.resolve("application.log")
        val env = MockEnvironment()
            .withProperty("OBSERVABILITY_ENVIRONMENT", "staging")
            .withProperty("APP_REVISION", "sha-20261219")
            .withProperty("logging.file.name", logFilePath.toString())
            .withProperty("logging.logback.rollingpolicy.max-file-size", "10MB")
            .withProperty("logging.logback.rollingpolicy.max-history", "7")
            .withProperty("logging.logback.rollingpolicy.total-size-cap", "200MB")
            .withProperty("logging.logback.rollingpolicy.clean-history-on-start", "true")

        val context = initializeLogging(env)
        val errorsAndWarnings = context.statusManager.copyOfStatusList.filter { it.level >= Status.WARN }
        assertTrue(errorsAndWarnings.isEmpty(), "Expected no Logback warnings/errors, found: $errorsAndWarnings")

        val root = context.getLogger(Logger.ROOT_LOGGER_NAME)
        val consoleAppender = root.getAppender("CONSOLE") as ConsoleAppender
        val fileAppender = root.getAppender("FILE") as OptionalRollingFileAppender
        val consoleEncoder = consoleAppender.encoder as BoardBuddyLogEncoder

        assertTrue(consoleEncoder.isStructuredMode)
        assertTrue(fileAppender.isStarted, "FILE appender should be active when logging.file.name is set")

        val testLogger = context.getLogger("com.boardbuddy.boardbuddyserver.event.application.EventService")
        val validRequestId = "550e8400-e29b-41d4-a716-446655440456"
        MDC.put(RequestIdFilter.MDC_KEY, validRequestId)
        testLogger.error("Failed to process event", IllegalStateException("database timeout", RuntimeException("socket closed")))

        val lines = Files.readAllLines(logFilePath, StandardCharsets.UTF_8)
        assertEquals(1, lines.size, "Expected exactly one single-line JSON log entry")

        val rawLine = lines.single()
        assertTrue(rawLine.toByteArray(StandardCharsets.UTF_8).size <= BoardBuddyStructuredLogFormatter.MAX_LOG_LINE_BYTES, "Expected concise JSON line under 720B formatter budget, got ${rawLine.length} chars: $rawLine")

        val json = objectMapper.readTree(rawLine)
        assertNotNull(json.get("timestamp").asString())
        assertEquals("ERROR", json.get("level").asString())
        assertEquals("c.b.b.e.a.EventService", json.get("logger").asString())
        assertEquals("Failed to process event", json.get("message").asString())
        assertEquals(validRequestId, json.get("requestId").asString())
        assertEquals("staging", json.get("environment").asString())
        assertEquals("sha-20261219", json.get("revision").asString())

        val exceptionSummary = json.get("exception").asString()
        assertTrue(exceptionSummary.contains("IllegalStateException: database timeout"))
        assertTrue(exceptionSummary.contains("caused by java.lang.RuntimeException: socket closed"))
    }

    @Test
    fun `structured formatter supports production environment and omits empty requestId`() {
        val env = MockEnvironment()
            .withProperty("sentry.environment", "production")
            .withProperty("boardbuddy.build.revision", "prod-v1.2")

        val formatter = BoardBuddyStructuredLogFormatter(env)
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        val event = LoggingEvent(
            Logger.FQCN,
            context.getLogger("com.boardbuddy.Startup"),
            Level.WARN,
            "Cache warmed\nwith newline",
            null,
            null
        ).apply { prepareForDeferredProcessing() }

        val formatted = formatter.format(event)
        assertTrue(formatted.endsWith("\n"))
        assertEquals(1, formatted.trimEnd('\n').lines().size)

        val json = objectMapper.readTree(formatted)
        assertEquals("WARN", json.get("level").asString())
        assertEquals("com.boardbuddy.Startup", json.get("logger").asString())
        assertEquals("Cache warmed with newline", json.get("message").asString())
        assertEquals("production", json.get("environment").asString())
        assertEquals("prod-v1.2", json.get("revision").asString())
        assertNull(json.get("requestId"))
        assertNull(json.get("exception"))
    }

    @Test
    fun `structured formatter enforces 720 UTF-8 byte budget for long Korean messages and exceptions without corrupting JSON`() {
        val formatter = BoardBuddyStructuredLogFormatter("staging", "sha-20261220")
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        val requestId = "550e8400-e29b-41d4-a716-446655440000"
        MDC.put(RequestIdFilter.MDC_KEY, requestId)

        // 1. Short message + long multi-byte Korean exception -> shrinks exception first while preserving message
        val koreanException = IllegalStateException(
            "시즌방 예약 처리 중 데이터베이스 연결 오류가 발생했습니다: ".repeat(12),
            RuntimeException("네트워크 소켓 타임아웃이 반복적으로 발생했습니다".repeat(6))
        )
        val exceptionOverflowEvent = LoggingEvent(
            Logger.FQCN,
            context.getLogger("com.boardbuddy.boardbuddyserver.reservation.application.ReservationService"),
            Level.ERROR,
            "예약 저장 실패",
            koreanException,
            null
        ).apply { prepareForDeferredProcessing() }

        val exceptionOverflowLine = formatter.format(exceptionOverflowEvent)
        assertValidBoundedJson(exceptionOverflowLine, "ERROR", requestId)
        val exceptionOverflowJson = objectMapper.readTree(exceptionOverflowLine)
        assertEquals("예약 저장 실패", exceptionOverflowJson.get("message").asString())
        assertTrue(exceptionOverflowJson.get("exception").asString().endsWith("..."))

        // 2. Long multi-byte Korean message + long multi-byte Korean exception + JSON quotes/backslashes + 4-byte emoji surrogates
        val longMessage = ("한글 로그 메시지 \"인용\" \\경로\\ 🔥 ".repeat(40))
        val emojiKoreanException = IllegalArgumentException("예외 메시지 🔥 \"특수문자\" ".repeat(25))
        val bothOverflowEvent = LoggingEvent(
            Logger.FQCN,
            context.getLogger("com.boardbuddy.boardbuddyserver.event.application.EventService"),
            Level.WARN,
            longMessage,
            emojiKoreanException,
            null
        ).apply { prepareForDeferredProcessing() }

        val bothOverflowLine = formatter.format(bothOverflowEvent)
        assertValidBoundedJson(bothOverflowLine, "WARN", requestId)
        val bothOverflowJson = objectMapper.readTree(bothOverflowLine)
        assertTrue(bothOverflowJson.get("message").asString().endsWith("..."))
        assertNull(bothOverflowJson.get("exception"))
        // Verify no lone/unpaired UTF-16 surrogates remain in parsed string fields
        assertNoUnpairedSurrogates(bothOverflowJson.get("message").asString())
    }

    @Test
    fun `structured formatter bounds environment and revision, omits non-UUID requestId, and abbreviates supplementary-plane loggers by code point`() {
        val formatter = BoardBuddyStructuredLogFormatter(
            environment = "staging-\"quote\"\\slash-" + "e".repeat(100),
            revision = "rev-한글-" + "r".repeat(1000)
        )
        val context = LoggerFactory.getILoggerFactory() as LoggerContext

        val invalidRequestIds = listOf(
            "req-not-a-uuid",
            "rider@example.com",
            "550E8400-E29B-41D4-A716-446655440000",
            " 550e8400-e29b-41d4-a716-446655440000 ",
            "x".repeat(600)
        )
        val supplementaryLoggerName = "🔥alpha.🚀beta.🌊gamma.🏂delta.❄️epsilon.EventService"

        for (badId in invalidRequestIds) {
            MDC.put(RequestIdFilter.MDC_KEY, badId)
            val event = LoggingEvent(
                Logger.FQCN,
                context.getLogger(supplementaryLoggerName),
                Level.ERROR,
                "Event with absurd metadata",
                null,
                null
            ).apply { prepareForDeferredProcessing() }

            val serialized = formatter.format(event)
            val byteSize = serialized.toByteArray(StandardCharsets.UTF_8).size
            assertTrue(
                byteSize <= BoardBuddyStructuredLogFormatter.MAX_LOG_LINE_BYTES,
                "Expected <= 720 UTF-8 bytes even with 1000-char revision & invalid requestId, got $byteSize"
            )
            val json = objectMapper.readTree(serialized)
            assertNull(json.get("requestId"), "Expected non-UUID MDC requestId '$badId' to be omitted")
            val envValue = json.get("environment").asString()
            val revValue = json.get("revision").asString()
            assertTrue(envValue.length <= BoardBuddyStructuredLogFormatter.MAX_ENVIRONMENT_LENGTH)
            assertTrue(revValue.length <= BoardBuddyStructuredLogFormatter.MAX_REVISION_LENGTH)
            assertTrue(envValue.all { it in '!'..'~' })
            assertTrue(revValue.all { it in '!'..'~' })

            val loggerValue = json.get("logger").asString()
            assertEquals("🔥.🚀.🌊.🏂.❄.EventService", loggerValue)
            assertNoUnpairedSurrogates(loggerValue)
        }
    }

    @Test
    fun `structured formatter redacts secrets and escaped JSON tokens before serialization and keeps 764-byte code=x entry within 768 bytes`() {
        val formatter = BoardBuddyStructuredLogFormatter("staging", "sha-20261220")
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        val requestId = "550e8400-e29b-41d4-a716-446655440000"
        MDC.put(RequestIdFilter.MDC_KEY, requestId)

        // 1. Escaped JSON tokens, escaped quotes inside JSON values, Bearer, query params, emails, phones in both message and exception
        val sensitiveMsg =
            """Upstream failed: {"token":"my\"JsonSecret"} {\"token\":\"EscapedSecret\"} Bearer BearerSecret99 code=oauthCode password=PassSecret rider@example.com 010-1234-5678"""
        val sensitiveEx = IllegalStateException(
            """Auth error {"password":"ex\"Secret"} token=ExToken99 070-0000-0000 victim@example.com"""
        )
        val secretEvent = LoggingEvent(
            Logger.FQCN,
            context.getLogger("com.boardbuddy.boardbuddyserver.auth.AuthService"),
            Level.ERROR,
            sensitiveMsg,
            sensitiveEx,
            null
        ).apply { prepareForDeferredProcessing() }

        val redactedLine = formatter.format(secretEvent)
        assertValidBoundedJson(redactedLine, "ERROR", requestId)
        for (secret in listOf(
            "JsonSecret",
            "EscapedSecret",
            "BearerSecret99",
            "oauthCode",
            "PassSecret",
            "rider@example.com",
            "010-1234-5678",
            "ex\"Secret",
            "ExToken99",
            "070-0000-0000",
            "victim@example.com"
        )) {
            assertFalse(redactedLine.contains(secret), "Structured JSON log leaked '$secret': $redactedLine")
        }

        // 2. Entry whose unredacted JSON would be ~764 bytes and contains `code=x` (which expands on redaction)
        val baseEvent = LoggingEvent(
            Logger.FQCN,
            context.getLogger("com.boardbuddy.Auth"),
            Level.WARN,
            "code=x ",
            null,
            null
        ).apply { prepareForDeferredProcessing() }
        val baseBytes = formatter.format(baseEvent).toByteArray(StandardCharsets.UTF_8).size
        // Build a message that would sit right at 764B if unredacted, so expanding `code=x` -> `code=[REDACTED]` would overflow 768B if done post-budget
        val paddingLength = maxOf(0, 764 - (baseBytes - "[REDACTED]".length + "x".length))
        val nearCapEvent = LoggingEvent(
            Logger.FQCN,
            context.getLogger("com.boardbuddy.Auth"),
            Level.WARN,
            "code=x " + "a".repeat(paddingLength),
            null,
            null
        ).apply { prepareForDeferredProcessing() }

        val nearCapLine = formatter.format(nearCapEvent)
        assertValidBoundedJson(nearCapLine, "WARN", requestId)
        val nearCapJson = objectMapper.readTree(nearCapLine)
        assertTrue(nearCapJson.get("message").asString().startsWith("code=[REDACTED] "))
        assertFalse(nearCapLine.contains("code=x"))
    }

    @Test
    fun `structured formatter redacts camelCase compound keys and 10000-char JSON tokens without StackOverflowError and preserves zipcode=x within 720B and 768B Alloy cap`() {
        val formatter = BoardBuddyStructuredLogFormatter("staging", "sha-20261220")
        val context = LoggerFactory.getILoggerFactory() as LoggerContext
        val requestId = "550e8400-e29b-41d4-a716-446655440000"
        MDC.put(RequestIdFilter.MDC_KEY, requestId)

        // 1. camelCase & compound secret keys in JSON, escaped JSON, and key=value forms
        val camelCaseMsg =
            """Auth payload {"accessToken":"secret123","refreshToken":"secret456","idToken":"idSecret789","sessionToken":"sessSecret000","apiKey":"apiSecret111","secretKey":"skSecret222"} {\"accessToken\":\"escSecret333\"} accessToken=qSecret444 refreshToken=qSecret555"""
        val camelCaseEvent = LoggingEvent(
            Logger.FQCN,
            context.getLogger("com.boardbuddy.boardbuddyserver.auth.AuthService"),
            Level.ERROR,
            camelCaseMsg,
            null,
            null
        ).apply { prepareForDeferredProcessing() }

        val camelCaseLine = formatter.format(camelCaseEvent)
        assertValidBoundedJson(camelCaseLine, "ERROR", requestId)
        for (secret in listOf(
            "secret123",
            "secret456",
            "idSecret789",
            "sessSecret000",
            "apiSecret111",
            "skSecret222",
            "escSecret333",
            "qSecret444",
            "qSecret555"
        )) {
            assertFalse(camelCaseLine.contains(secret), "Structured JSON log leaked '$secret': $camelCaseLine")
        }

        // 2. 10,000+ char JSON and escaped-JSON token values must redact linearly without StackOverflowError
        val hugeToken = "T".repeat(10_500)
        val hugeJsonMsg = """{"accessToken":"$hugeToken","refreshToken":"a\"${"B".repeat(10_500)}"}"""
        val hugeEscapedJsonMsg = """{\"accessToken\":\"$hugeToken\",\"refreshToken\":\"a\\\"${"C".repeat(10_500)}\"}"""

        val redactedHugeJson = BoardBuddyStructuredLogFormatter.redactSensitive(hugeJsonMsg)
        assertEquals("""{"accessToken":"[REDACTED]","refreshToken":"[REDACTED]"}""", redactedHugeJson)

        val redactedHugeEscaped = BoardBuddyStructuredLogFormatter.redactSensitive(hugeEscapedJsonMsg)
        assertEquals("""{\"accessToken\":\"[REDACTED]\",\"refreshToken\":\"[REDACTED]\"}""", redactedHugeEscaped)

        val hugeEvent = LoggingEvent(
            Logger.FQCN,
            context.getLogger("com.boardbuddy.boardbuddyserver.auth.AuthService"),
            Level.ERROR,
            "Token dump: $hugeJsonMsg",
            null,
            null
        ).apply { prepareForDeferredProcessing() }
        val hugeLine = formatter.format(hugeEvent)
        assertValidBoundedJson(hugeLine, "ERROR", requestId)
        assertFalse(hugeLine.contains("TTTTTT"), "Huge token leaked into formatted line: $hugeLine")

        // 3. 764-byte payload containing `zipcode=x` must NOT falsely trigger `code=` redaction,
        //    must be bounded <= 720 UTF-8 bytes by the formatter, and must stay <= 768 bytes after Alloy simulation.
        val zipBaseEvent = LoggingEvent(
            Logger.FQCN,
            context.getLogger("com.boardbuddy.Auth"),
            Level.WARN,
            "zipcode=x ",
            null,
            null
        ).apply { prepareForDeferredProcessing() }
        val zipBaseBytes = formatter.format(zipBaseEvent).toByteArray(StandardCharsets.UTF_8).size
        val zipPadding = maxOf(0, 764 - zipBaseBytes)
        val zipEvent = LoggingEvent(
            Logger.FQCN,
            context.getLogger("com.boardbuddy.Auth"),
            Level.WARN,
            "zipcode=x " + "z".repeat(zipPadding),
            null,
            null
        ).apply { prepareForDeferredProcessing() }

        val zipFormatted = formatter.format(zipEvent)
        assertValidBoundedJson(zipFormatted, "WARN", requestId)
        val zipFormattedBytes = zipFormatted.toByteArray(StandardCharsets.UTF_8).size
        assertTrue(zipFormattedBytes <= 720, "Expected <= 720 UTF-8 bytes, got $zipFormattedBytes")
        val zipMessage = objectMapper.readTree(zipFormatted).get("message").asString()
        assertTrue(zipMessage.startsWith("zipcode=x "), "Expected zipcode=x to remain unredacted, got: $zipMessage")
        assertFalse(zipMessage.contains("[REDACTED]"), "zipcode=x must not trigger code= redaction: $zipMessage")

        // Simulate Alloy privacy query-secret stage (`\b(...|code|state)=...`) on formatted line and on raw 764B line
        val alloyQueryRegex = Regex(
            """(?i)\b(?:[A-Za-z0-9_-]*(?:password|passwd|secret|token|api_?key)[A-Za-z0-9_-]*|code|state)=([^&\s,;"}\\]+)"""
        )
        val afterAlloyZip = alloyQueryRegex.replace(zipFormatted) { match ->
            match.value.replaceRange(
                match.groups[1]!!.range.first - match.range.first,
                match.groups[1]!!.range.last - match.range.first + 1,
                "[REDACTED]"
            )
        }
        assertEquals(zipFormatted, afterAlloyZip, "Alloy privacy rules must not rewrite zipcode=x")
        assertTrue(
            afterAlloyZip.toByteArray(StandardCharsets.UTF_8).size <= 768,
            "Formatted line after Alloy simulation must stay <= 768 UTF-8 bytes"
        )
    }

    @Test
    fun `redacts quoted key-value secrets, unterminated json secrets, trailing-dot emails, and scans 16k unmatched chars in linear time`() {
        val redacted = BoardBuddyStructuredLogFormatter.redactSensitive(
            """accessToken="dummyValue" password="one \"two\"" password = "three four" Contact rider@example.com. {"accessToken":"unterminatedSecret"""
        )
        assertFalse(redacted.contains("dummyValue"), "Quoted accessToken must be redacted: $redacted")
        assertFalse(redacted.contains("one"), "Quoted escaped password must be redacted: $redacted")
        assertFalse(redacted.contains("two"), "Quoted escaped password tail must be redacted: $redacted")
        assertFalse(redacted.contains("three"), "Quoted multi-word password must be redacted: $redacted")
        assertFalse(redacted.contains("four"), "Quoted multi-word password tail must be redacted: $redacted")
        assertFalse(redacted.contains("rider@example.com"), "Email before sentence period must be redacted: $redacted")
        assertTrue(redacted.contains("[REDACTED_EMAIL]."), "Sentence period after email should stay intact: $redacted")
        assertFalse(redacted.contains("unterminatedSecret"), "Unterminated JSON secret must be redacted: $redacted")

        val longUnmatched = "a".repeat(16_000)
        val startNs = System.nanoTime()
        val unchanged = BoardBuddyStructuredLogFormatter.redactSensitive(longUnmatched)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
        assertEquals(longUnmatched, unchanged)
        assertTrue(elapsedMs < 200, "Linear email redaction must stay fast on 16k unmatched chars, took ${elapsedMs}ms")
    }

    private fun assertValidBoundedJson(serialized: String, expectedLevel: String, expectedRequestId: String) {
        assertTrue(serialized.endsWith("\n"), "Expected trailing newline")
        assertEquals(1, serialized.trimEnd('\n').lines().size, "Expected single-line JSON")
        val byteSize = serialized.toByteArray(StandardCharsets.UTF_8).size
        assertTrue(
            byteSize <= BoardBuddyStructuredLogFormatter.MAX_LOG_LINE_BYTES,
            "Expected serialized UTF-8 byte size <= 720, got $byteSize: $serialized"
        )
        val json = objectMapper.readTree(serialized)
        assertNotNull(json.get("timestamp").asString())
        assertEquals(expectedLevel, json.get("level").asString())
        assertNotNull(json.get("logger").asString())
        assertEquals(expectedRequestId, json.get("requestId").asString())
        assertEquals("staging", json.get("environment").asString())
        assertEquals("sha-20261220", json.get("revision").asString())
    }

    private fun assertNoUnpairedSurrogates(text: String) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (Character.isHighSurrogate(ch)) {
                assertTrue(i + 1 < text.length && Character.isLowSurrogate(text[i + 1]), "Unpaired high surrogate at $i")
                i += 2
            } else {
                assertFalse(Character.isLowSurrogate(ch), "Unpaired low surrogate at $i")
                i++
            }
        }
    }

    private fun initializeLogging(env: MockEnvironment): LoggerContext {
        loggingSystem.cleanUp()
        loggingSystem.initialize(LoggingInitializationContext(env), null, LogFile.get(env))
        return LoggerFactory.getILoggerFactory() as LoggerContext
    }
}
