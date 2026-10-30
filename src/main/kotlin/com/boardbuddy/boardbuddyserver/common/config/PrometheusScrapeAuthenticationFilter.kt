package com.boardbuddy.boardbuddyserver.common.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

@Component
class PrometheusScrapeAuthenticationFilter(
    @Value("\${METRICS_SCRAPE_TOKEN:}") private val scrapeToken: String
) : OncePerRequestFilter() {
    override fun shouldNotFilter(request: HttpServletRequest): Boolean =
        request.requestURI != PROMETHEUS_PATH

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val suppliedToken = request.getHeader("Authorization")
            ?.takeIf { it.startsWith(BEARER_PREFIX) }
            ?.removePrefix(BEARER_PREFIX)

        if (scrapeToken.isBlank() || suppliedToken == null || !constantTimeEquals(scrapeToken, suppliedToken)) {
            SecurityContextHolder.clearContext()
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED)
            return
        }

        SecurityContextHolder.getContext().authentication = UsernamePasswordAuthenticationToken(
            "prometheus",
            null,
            listOf(SimpleGrantedAuthority(METRICS_AUTHORITY))
        )
        filterChain.doFilter(request, response)
    }

    private fun constantTimeEquals(expected: String, actual: String): Boolean =
        MessageDigest.isEqual(
            expected.toByteArray(StandardCharsets.UTF_8),
            actual.toByteArray(StandardCharsets.UTF_8)
        )

    companion object {
        const val PROMETHEUS_PATH = "/actuator/prometheus"
        const val METRICS_AUTHORITY = "ROLE_METRICS"
        private const val BEARER_PREFIX = "Bearer "
    }
}
