package com.boardbuddy.boardbuddyserver.common.filter

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import jakarta.servlet.FilterChain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.web.servlet.HandlerMapping
import java.util.concurrent.TimeUnit

class HttpAccessLogFilterTest {

    private lateinit var accessLogger: Logger
    private var previousLevel: Level? = null
    private lateinit var appender: ListAppender<ILoggingEvent>
    private val requestIdFilter = RequestIdFilter()

    @BeforeEach
    fun setUp() {
        accessLogger = LoggerFactory.getLogger(HttpAccessLogFilter::class.java) as Logger
        previousLevel = accessLogger.level
        accessLogger.level = Level.INFO
        appender = ListAppender<ILoggingEvent>().apply { start() }
        accessLogger.addAppender(appender)
        MDC.clear()
    }

    @AfterEach
    fun tearDown() {
        accessLogger.detachAppender(appender)
        appender.stop()
        accessLogger.level = previousLevel
        MDC.clear()
    }

    @Test
    fun `runs right after RequestIdFilter`() {
        assertEquals(RequestIdFilter.FILTER_ORDER + 1, HttpAccessLogFilter.FILTER_ORDER)
    }

    @Test
    fun `normalizes valid uppercase UUID X-Request-Id to lowercase and logs matched MVC pattern at INFO`() {
        val filter = fixedDurationFilter(27)
        val rawUuid = "550E8400-E29B-41D4-A716-446655440000"
        val normalizedUuid = "550e8400-e29b-41d4-a716-446655440000"
        val request = MockHttpServletRequest("GET", "/api/events").apply {
            addHeader(RequestIdFilter.HEADER, rawUuid)
        }
        val response = MockHttpServletResponse()

        runWithRequestId(filter, request, response) { req, res ->
            req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/events")
            res.status = 200
        }

        assertEquals(normalizedUuid, response.getHeader(RequestIdFilter.HEADER))
        assertNull(MDC.get(RequestIdFilter.MDC_KEY))
        assertEquals(1, appender.list.size)
        val event = appender.list.single()
        assertEquals(Level.INFO, event.level)
        assertEquals(normalizedUuid, event.mdcPropertyMap[RequestIdFilter.MDC_KEY])
        assertEquals(
            "http_access method=GET path=/api/events status=200 durationMs=27 requestId=$normalizedUuid",
            event.formattedMessage
        )
    }

    @Test
    fun `replaces arbitrary strings emails phones tokens and control chars in X-Request-Id with a fresh lowercase UUID`() {
        val filter = fixedDurationFilter(5)
        val rejectedInputs = listOf(
            "req-200-abc",
            "user@example.com",
            "010-1234-5678",
            "eyJhbGciOiJIUzI1NiJ9.payload.sig",
            "550e8400e29b41d4a716446655440000",
            "  550e8400-e29b-41d4-a716-446655440000  ",
            "\t550e8400-e29b-41d4-a716-446655440000\t",
            "550e8400-e29b-41d4-a716-446655440000-extra",
            "550e8400-e29b-41d4-a716-446655440000\r\n",
            "bad-id\r\nFAKE LOG LINE",
            "a".repeat(128)
        )

        for (rawHeader in rejectedInputs) {
            appender.list.clear()
            val request = MockHttpServletRequest("GET", "/api/events").apply {
                addHeader(RequestIdFilter.HEADER, rawHeader)
            }
            val response = MockHttpServletResponse()

            runWithRequestId(filter, request, response) { req, res ->
                req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/events")
                res.status = 200
            }

            val emittedId = response.getHeader(RequestIdFilter.HEADER)
            assertNotNull(emittedId, "Expected generated UUID for input: $rawHeader")
            assertNotEquals(rawHeader.trim().lowercase(), emittedId)
            assertTrue(
                LOWERCASE_UUID_REGEX.matches(emittedId!!),
                "Expected canonical 36-char lowercase UUID, got: $emittedId"
            )
            val message = appender.list.single().formattedMessage
            assertFalse(message.contains(rawHeader.trim()), "Leaked raw X-Request-Id input into log: $message")
            assertTrue(message.contains("requestId=$emittedId"))
            assertNull(MDC.get(RequestIdFilter.MDC_KEY))
        }
    }

    @Test
    fun `emits method=UNKNOWN for non-standard or sensitive HTTP methods and preserves allowlisted methods`() {
        val filter = fixedDurationFilter(3)

        val allowedMethods = listOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "TRACE")
        for (method in allowedMethods) {
            appender.list.clear()
            val request = MockHttpServletRequest(method, "/api/events")
            val response = MockHttpServletResponse()
            runWithRequestId(filter, request, response) { req, res ->
                req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/events")
                res.status = 200
            }
            assertTrue(appender.list.single().formattedMessage.contains("method=$method "))
        }

        val rejectedMethods = listOf(
            "SECRET_TOKEN_METHOD",
            "rider@example.com",
            "010-1234-5678",
            "PROPFIND",
            "get",
            " GET ",
            "GET\r\nFAKE",
            ""
        )
        for (method in rejectedMethods) {
            appender.list.clear()
            val request = MockHttpServletRequest(method, "/api/events")
            val response = MockHttpServletResponse()
            runWithRequestId(filter, request, response) { req, res ->
                req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/events")
                res.status = 405
            }
            val message = appender.list.single().formattedMessage
            assertTrue(message.contains("method=UNKNOWN "), "Expected method=UNKNOWN for '$method', got: $message")
            if (method.isNotBlank()) {
                assertFalse(message.contains(method.trim()), "Leaked arbitrary method '$method': $message")
            }
        }
    }

    @Test
    fun `logs matched route template and never logs raw invitation tokens or URL-encoded credentials`() {
        val filter = fixedDurationFilter(9)
        val invitationRequest = MockHttpServletRequest(
            "GET",
            "/api/season-house-invitations/secret-tok-123/preview"
        ).apply {
            queryString = "token=jwt-secret&phone=010-1234-5678&email=user@example.com"
            addHeader("Authorization", "Bearer super-secret-jwt")
            addHeader("Cookie", "SESSION=cookie-secret")
            addHeader(RequestIdFilter.HEADER, "11111111-2222-3333-4444-555555555555")
            setContent("""{"phone":"010-9999-8888","email":"body@example.com"}""".toByteArray())
        }
        val invitationResponse = MockHttpServletResponse()

        runWithRequestId(filter, invitationRequest, invitationResponse) { req, res ->
            req.setAttribute(
                HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,
                "/api/season-house-invitations/{token}/preview"
            )
            res.status = 200
        }

        val message = appender.list.single().formattedMessage
        assertEquals(
            "http_access method=GET path=/api/season-house-invitations/{token}/preview status=200 durationMs=9 requestId=11111111-2222-3333-4444-555555555555",
            message
        )
        for (secret in listOf(
            "secret-tok-123",
            "?",
            "jwt-secret",
            "010-1234-5678",
            "010-9999-8888",
            "user@example.com",
            "body@example.com",
            "super-secret-jwt",
            "cookie-secret"
        )) {
            assertFalse(message.contains(secret), "Log message leaked '$secret': $message")
        }

        appender.list.clear()
        val encodedCredRequest = MockHttpServletRequest(
            "GET",
            "/api/auth/callback/user%3Apass%40secret-token-999"
        )
        val encodedCredResponse = MockHttpServletResponse()

        runWithRequestId(filter, encodedCredRequest, encodedCredResponse) { _, res ->
            res.status = 404
        }

        val unmatchedMsg = appender.list.single().formattedMessage
        assertTrue(unmatchedMsg.contains("path=<unmatched> status=404"))
        assertFalse(unmatchedMsg.contains("user%3A"))
        assertFalse(unmatchedMsg.contains("secret-token-999"))
    }

    @Test
    fun `logs unmatched 404 requests with fixed unmatched token and never raw path`() {
        val filter = fixedDurationFilter(12)
        val missingAttrRequest = MockHttpServletRequest("GET", "/api/season-house-invitations/probe-secret-404/accept")
        val missingAttrResponse = MockHttpServletResponse()

        runWithRequestId(filter, missingAttrRequest, missingAttrResponse) { _, res ->
            res.status = 404
        }

        val catchAllRequest = MockHttpServletRequest("GET", "/nonexistent/probe-catchall-secret")
        val catchAllResponse = MockHttpServletResponse()
        runWithRequestId(filter, catchAllRequest, catchAllResponse) { req, res ->
            req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/**")
            res.status = 404
        }

        assertEquals(2, appender.list.size)
        for ((event, leaked) in listOf(
            appender.list[0] to "probe-secret-404",
            appender.list[1] to "probe-catchall-secret"
        )) {
            assertEquals(Level.WARN, event.level)
            assertTrue(event.formattedMessage.contains("path=<unmatched>"))
            assertTrue(event.formattedMessage.contains("status=404"))
            assertFalse(event.formattedMessage.contains(leaked))
        }
    }

    @Test
    fun `logs 401 and 403 security rejections without MVC pattern as fixed rejected token`() {
        val filter = fixedDurationFilter(7)

        for (status in listOf(401, 403)) {
            appender.list.clear()
            val request = MockHttpServletRequest(
                "POST",
                "/api/season-house-invitations/secret-rejected-$status/accept"
            )
            val response = MockHttpServletResponse()

            runWithRequestId(filter, request, response) { _, res ->
                res.status = status
            }

            assertEquals(1, appender.list.size)
            val event = appender.list.single()
            assertEquals(Level.WARN, event.level)
            assertTrue(event.formattedMessage.contains("path=<rejected> status=$status"))
            assertFalse(event.formattedMessage.contains("secret-rejected-$status"))
            assertFalse(event.formattedMessage.contains("season-house-invitations"))
        }
    }

    @Test
    fun `logs 5xx responses and uncaught exceptions at ERROR and falls back to unresolved when unmatched`() {
        val filter = fixedDurationFilter(85)
        val uuid503 = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
        val request503 = MockHttpServletRequest("GET", "/api/reservations/secret-99").apply {
            addHeader(RequestIdFilter.HEADER, uuid503)
        }
        val response503 = MockHttpServletResponse()

        runWithRequestId(filter, request503, response503) { req, res ->
            req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/reservations/{id}")
            res.status = 503
        }

        val uuidBoom = "12345678-1234-1234-1234-1234567890ab"
        val requestBoom = MockHttpServletRequest("DELETE", "/api/reservations/secret-boom").apply {
            addHeader(RequestIdFilter.HEADER, uuidBoom)
        }
        val responseBoom = MockHttpServletResponse()

        assertThrows(IllegalStateException::class.java) {
            runWithRequestId(filter, requestBoom, responseBoom) { _, _ ->
                throw IllegalStateException("simulated failure")
            }
        }

        assertEquals(2, appender.list.size)
        assertEquals(Level.ERROR, appender.list[0].level)
        assertTrue(appender.list[0].formattedMessage.contains("path=/api/reservations/{id} status=503"))
        assertFalse(appender.list[0].formattedMessage.contains("secret-99"))

        assertEquals(Level.ERROR, appender.list[1].level)
        assertTrue(appender.list[1].formattedMessage.contains("path=<unresolved> status=500"))
        assertTrue(appender.list[1].formattedMessage.contains("requestId=$uuidBoom"))
        assertFalse(appender.list[1].formattedMessage.contains("secret-boom"))
    }

    @Test
    fun `skips healthy actuator health and prometheus endpoints at INFO and logs them at DEBUG without raw URI`() {
        val filter = fixedDurationFilter(4)
        val quietRequests = listOf(
            "/actuator/health" to "/actuator/health",
            "/actuator/health/liveness" to "/actuator/health/{*path}",
            "/actuator/health/readiness" to "/actuator/health/{*path}",
            "/actuator/prometheus" to "/actuator/prometheus",
            "/actuator/health/custom" to null
        )

        for ((rawUri, pattern) in quietRequests) {
            runWithRequestId(filter, MockHttpServletRequest("GET", rawUri), MockHttpServletResponse()) { req, res ->
                if (pattern != null) {
                    req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, pattern)
                }
                res.status = 200
            }
        }
        assertTrue(appender.list.isEmpty(), "Expected no INFO logs for healthy actuator paths")

        accessLogger.level = Level.DEBUG
        for ((rawUri, pattern) in quietRequests) {
            runWithRequestId(filter, MockHttpServletRequest("GET", rawUri), MockHttpServletResponse()) { req, res ->
                if (pattern != null) {
                    req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, pattern)
                }
                res.status = 200
            }
        }
        assertEquals(quietRequests.size, appender.list.size)
        assertTrue(appender.list.all { it.level == Level.DEBUG })
        assertTrue(appender.list.last().formattedMessage.contains("path=<unresolved>"))
        assertFalse(appender.list.last().formattedMessage.contains("/actuator/health/custom"))
    }

    @Test
    fun `still logs failing actuator health or prometheus requests at WARN or ERROR`() {
        val filter = fixedDurationFilter(6)

        runWithRequestId(
            filter,
            MockHttpServletRequest("GET", "/actuator/prometheus"),
            MockHttpServletResponse()
        ) { _, res -> res.status = 401 }

        runWithRequestId(
            filter,
            MockHttpServletRequest("GET", "/actuator/health/readiness"),
            MockHttpServletResponse()
        ) { req, res ->
            req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/actuator/health/{*path}")
            res.status = 503
        }

        assertEquals(2, appender.list.size)
        assertEquals(Level.WARN, appender.list[0].level)
        assertTrue(appender.list[0].formattedMessage.contains("path=<rejected> status=401"))
        assertEquals(Level.ERROR, appender.list[1].level)
        assertTrue(appender.list[1].formattedMessage.contains("path=/actuator/health/{*path} status=503"))
    }

    private fun fixedDurationFilter(durationMs: Long): HttpAccessLogFilter {
        var calls = 0
        return HttpAccessLogFilter {
            val current = calls++
            if (current % 2 == 0) 1_000_000L else 1_000_000L + TimeUnit.MILLISECONDS.toNanos(durationMs)
        }
    }

    private fun runWithRequestId(
        accessFilter: HttpAccessLogFilter,
        request: MockHttpServletRequest,
        response: MockHttpServletResponse,
        handler: (MockHttpServletRequest, MockHttpServletResponse) -> Unit
    ) {
        val innerChain = FilterChain { req, res ->
            handler(req as MockHttpServletRequest, res as MockHttpServletResponse)
        }
        val outerChain = FilterChain { req, res ->
            accessFilter.doFilter(req, res, innerChain)
        }
        requestIdFilter.doFilter(request, response, outerChain)
    }

    companion object {
        private val LOWERCASE_UUID_REGEX = Regex(
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"
        )
    }
}
