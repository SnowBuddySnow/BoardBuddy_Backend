package com.boardbuddy.boardbuddyserver.common.config

import jakarta.servlet.FilterChain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.security.core.context.SecurityContextHolder

class PrometheusScrapeAuthenticationFilterTest {
    private val filter = PrometheusScrapeAuthenticationFilter("metrics-secret")

    @AfterEach
    fun clearSecurityContext() {
        SecurityContextHolder.clearContext()
    }

    @Test
    fun `accepts the configured bearer token`() {
        val request = MockHttpServletRequest("GET", "/actuator/prometheus").apply {
            addHeader("Authorization", "Bearer metrics-secret")
        }
        val response = MockHttpServletResponse()
        val chain = mock<FilterChain>()

        filter.doFilter(request, response, chain)

        verify(chain).doFilter(request, response)
        assertTrue(SecurityContextHolder.getContext().authentication?.authorities?.any { it.authority == "ROLE_METRICS" } == true)
    }

    @Test
    fun `rejects an invalid bearer token`() {
        val request = MockHttpServletRequest("GET", "/actuator/prometheus").apply {
            addHeader("Authorization", "Bearer wrong")
        }
        val response = MockHttpServletResponse()
        val chain = mock<FilterChain>()

        filter.doFilter(request, response, chain)

        assertEquals(401, response.status)
        assertNull(SecurityContextHolder.getContext().authentication)
        verifyNoInteractions(chain)
    }
}
