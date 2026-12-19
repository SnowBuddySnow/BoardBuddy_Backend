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
    fun `logs 2xx requests at INFO with duration and correlated requestId`() {
        val filter = fixedDurationFilter(27)
        val request = MockHttpServletRequest("GET", "/api/events").apply {
            addHeader(RequestIdFilter.HEADER, "req-200-abc")
        }
        val response = MockHttpServletResponse()

        runWithRequestId(filter, request, response) { _, res ->
            res.status = 200
        }

        assertEquals("req-200-abc", response.getHeader(RequestIdFilter.HEADER))
        assertNull(MDC.get(RequestIdFilter.MDC_KEY))
        assertEquals(1, appender.list.size)
        val event = appender.list.single()
        assertEquals(Level.INFO, event.level)
        assertEquals("req-200-abc", event.mdcPropertyMap[RequestIdFilter.MDC_KEY])
        assertEquals(
            "http_access method=GET path=/api/events status=200 durationMs=27 requestId=req-200-abc",
            event.formattedMessage
        )
    }

    @Test
    fun `logs 4xx requests at WARN`() {
        val filter = fixedDurationFilter(12)
        val request = MockHttpServletRequest("POST", "/api/events/42/applications")
        val response = MockHttpServletResponse()

        runWithRequestId(filter, request, response) { _, res ->
            res.status = 404
        }

        val generatedRequestId = response.getHeader(RequestIdFilter.HEADER)
        assertNotNull(generatedRequestId)
        assertEquals(1, appender.list.size)
        val event = appender.list.single()
        assertEquals(Level.WARN, event.level)
        assertEquals(generatedRequestId, event.mdcPropertyMap[RequestIdFilter.MDC_KEY])
        assertTrue(event.formattedMessage.contains("method=POST"))
        assertTrue(event.formattedMessage.contains("path=/api/events/42/applications"))
        assertTrue(event.formattedMessage.contains("status=404"))
        assertTrue(event.formattedMessage.contains("durationMs=12"))
        assertTrue(event.formattedMessage.contains("requestId=$generatedRequestId"))
    }

    @Test
    fun `logs 5xx responses and uncaught exceptions at ERROR`() {
        val filter = fixedDurationFilter(85)
        val request503 = MockHttpServletRequest("GET", "/api/reservations").apply {
            addHeader(RequestIdFilter.HEADER, "req-503")
        }
        val response503 = MockHttpServletResponse()

        runWithRequestId(filter, request503, response503) { _, res ->
            res.status = 503
        }

        val requestBoom = MockHttpServletRequest("DELETE", "/api/reservations/9").apply {
            addHeader(RequestIdFilter.HEADER, "req-boom")
        }
        val responseBoom = MockHttpServletResponse()

        assertThrows(IllegalStateException::class.java) {
            runWithRequestId(filter, requestBoom, responseBoom) { _, _ ->
                throw IllegalStateException("simulated failure")
            }
        }

        assertEquals(2, appender.list.size)
        assertEquals(Level.ERROR, appender.list[0].level)
        assertTrue(appender.list[0].formattedMessage.contains("status=503"))
        assertEquals(Level.ERROR, appender.list[1].level)
        assertTrue(appender.list[1].formattedMessage.contains("status=500"))
        assertTrue(appender.list[1].formattedMessage.contains("requestId=req-boom"))
    }

    @Test
    fun `strips query string and never logs headers cookies tokens or PII`() {
        val filter = fixedDurationFilter(9)
        val request = MockHttpServletRequest("GET", "/api/users/me").apply {
            queryString = "token=jwt-secret&phone=010-1234-5678&email=user@example.com"
            addHeader("Authorization", "Bearer super-secret-jwt")
            addHeader("Cookie", "SESSION=cookie-secret")
            addHeader(RequestIdFilter.HEADER, "req-pii-check")
            setContent("""{"phone":"010-9999-8888","email":"body@example.com"}""".toByteArray())
        }
        val response = MockHttpServletResponse()

        runWithRequestId(filter, request, response) { _, res ->
            res.status = 200
        }

        assertEquals(1, appender.list.size)
        val message = appender.list.single().formattedMessage
        assertEquals(
            "http_access method=GET path=/api/users/me status=200 durationMs=9 requestId=req-pii-check",
            message
        )
        assertFalse(message.contains("?"))
        assertFalse(message.contains("jwt-secret"))
        assertFalse(message.contains("010-1234-5678"))
        assertFalse(message.contains("010-9999-8888"))
        assertFalse(message.contains("user@example.com"))
        assertFalse(message.contains("body@example.com"))
        assertFalse(message.contains("super-secret-jwt"))
        assertFalse(message.contains("cookie-secret"))
    }

    @Test
    fun `strips defensive query fragment or newline embedded in raw requestURI`() {
        val filter = fixedDurationFilter(3)
        val request = MockHttpServletRequest("GET", "/api/auth/callback?code=secret-code#frag")
        val response = MockHttpServletResponse()

        runWithRequestId(filter, request, response) { _, res ->
            res.status = 200
        }

        val message = appender.list.single().formattedMessage
        assertTrue(message.contains("path=/api/auth/callback "))
        assertFalse(message.contains("secret-code"))
        assertFalse(message.contains("frag"))
    }

    @Test
    fun `skips healthy actuator health and prometheus endpoints at INFO and logs them at DEBUG only`() {
        val filter = fixedDurationFilter(4)
        val quietPaths = listOf(
            "/actuator/health",
            "/actuator/health/liveness",
            "/actuator/health/readiness",
            "/actuator/prometheus"
        )

        for (path in quietPaths) {
            runWithRequestId(filter, MockHttpServletRequest("GET", path), MockHttpServletResponse()) { _, res ->
                res.status = 200
            }
        }
        assertTrue(appender.list.isEmpty(), "Expected no INFO logs for healthy actuator paths")

        accessLogger.level = Level.DEBUG
        for (path in quietPaths) {
            runWithRequestId(filter, MockHttpServletRequest("GET", path), MockHttpServletResponse()) { _, res ->
                res.status = 200
            }
        }
        assertEquals(quietPaths.size, appender.list.size)
        assertTrue(appender.list.all { it.level == Level.DEBUG })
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
        ) { _, res -> res.status = 503 }

        assertEquals(2, appender.list.size)
        assertEquals(Level.WARN, appender.list[0].level)
        assertTrue(appender.list[0].formattedMessage.contains("path=/actuator/prometheus status=401"))
        assertEquals(Level.ERROR, appender.list[1].level)
        assertTrue(appender.list[1].formattedMessage.contains("path=/actuator/health/readiness status=503"))
    }

    @Test
    fun `replaces header injection in X-Request-Id with a fresh UUID`() {
        val filter = fixedDurationFilter(5)
        val request = MockHttpServletRequest("GET", "/api/events").apply {
            addHeader(RequestIdFilter.HEADER, "bad-id\r\nFAKE LOG LINE")
        }
        val response = MockHttpServletResponse()

        runWithRequestId(filter, request, response) { _, res ->
            res.status = 200
        }

        val emittedId = response.getHeader(RequestIdFilter.HEADER)
        assertNotNull(emittedId)
        assertNotEquals("bad-id\r\nFAKE LOG LINE", emittedId)
        assertFalse(emittedId!!.contains('\n'))
        assertFalse(appender.list.single().formattedMessage.contains("FAKE LOG LINE"))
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
}
