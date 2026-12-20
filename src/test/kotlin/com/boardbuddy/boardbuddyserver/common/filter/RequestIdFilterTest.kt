package com.boardbuddy.boardbuddyserver.common.filter

import jakarta.servlet.FilterChain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RequestIdFilterTest {

    private val filter = RequestIdFilter()
    private val strictLowercaseUuid =
        Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    @BeforeEach
    @AfterEach
    fun clearMdc() {
        MDC.remove(RequestIdFilter.MDC_KEY)
    }

    @Test
    fun `declares explicit high-precedence filter order`() {
        val orderAnnotation = RequestIdFilter::class.java.getAnnotation(Order::class.java)
        assertNotNull(orderAnnotation)
        assertEquals(Ordered.HIGHEST_PRECEDENCE + 10, RequestIdFilter.FILTER_ORDER)
        assertEquals(RequestIdFilter.FILTER_ORDER, orderAnnotation.value)
    }

    @Test
    fun `accepts canonical UUID header and normalizes to lowercase in MDC and response`() {
        val request = MockHttpServletRequest().apply {
            addHeader(RequestIdFilter.HEADER, "550E8400-E29B-41D4-A716-446655440000")
        }
        val response = MockHttpServletResponse()
        var mdcDuringFilter: String? = null

        filter.doFilter(request, response, FilterChain { _, _ ->
            mdcDuringFilter = MDC.get(RequestIdFilter.MDC_KEY)
        })

        assertEquals("550e8400-e29b-41d4-a716-446655440000", mdcDuringFilter)
        assertEquals("550e8400-e29b-41d4-a716-446655440000", response.getHeader(RequestIdFilter.HEADER))
        assertNull(MDC.get(RequestIdFilter.MDC_KEY))
    }

    @Test
    fun `replaces caller-sent email, phone, token, or padded X-Request-Id with a fresh UUID`() {
        val maliciousHeaders = listOf(
            "rider@example.com",
            "010-1234-5678",
            "070-0000-0000",
            "Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig",
            "  550e8400-e29b-41d4-a716-446655440000  ",
            "\t550e8400-e29b-41d4-a716-446655440000\t",
            "550e8400-e29b-41d4-a716-446655440000\r\nX-Injected: true",
            "req-12345",
            "",
            "   ",
        )

        for (headerValue in maliciousHeaders) {
            val request = MockHttpServletRequest().apply {
                addHeader(RequestIdFilter.HEADER, headerValue)
            }
            val response = MockHttpServletResponse()
            var mdcDuringFilter: String? = null

            filter.doFilter(request, response, FilterChain { _, _ ->
                mdcDuringFilter = MDC.get(RequestIdFilter.MDC_KEY)
            })

            assertNotNull(mdcDuringFilter)
            assertTrue(
                strictLowercaseUuid.matches(mdcDuringFilter!!),
                "Expected fresh lowercase UUID for header '$headerValue', got '$mdcDuringFilter'",
            )
            assertNotEquals(headerValue.trim().lowercase(), mdcDuringFilter)
            assertEquals(mdcDuringFilter, response.getHeader(RequestIdFilter.HEADER))
            assertNull(MDC.get(RequestIdFilter.MDC_KEY))
        }
    }

    @Test
    fun `generates a fresh UUID when header is missing and cleans up MDC on exception`() {
        val request = MockHttpServletRequest()
        val response = MockHttpServletResponse()
        var mdcDuringFilter: String? = null

        val caught = runCatching {
            filter.doFilter(request, response, FilterChain { _, _ ->
                mdcDuringFilter = MDC.get(RequestIdFilter.MDC_KEY)
                throw IllegalStateException("downstream failure")
            })
        }.exceptionOrNull()

        assertTrue(caught is IllegalStateException)
        assertNotNull(mdcDuringFilter)
        assertTrue(strictLowercaseUuid.matches(mdcDuringFilter!!))
        assertEquals(mdcDuringFilter, response.getHeader(RequestIdFilter.HEADER))
        assertNull(MDC.get(RequestIdFilter.MDC_KEY))
    }
}
