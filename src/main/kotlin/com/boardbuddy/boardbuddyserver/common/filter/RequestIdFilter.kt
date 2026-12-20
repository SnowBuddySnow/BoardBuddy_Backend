package com.boardbuddy.boardbuddyserver.common.filter

import jakarta.servlet.FilterChain
import jakarta.servlet.ServletException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import java.io.IOException
import java.util.Locale
import java.util.UUID

@Component
@Order(RequestIdFilter.FILTER_ORDER)
class RequestIdFilter : OncePerRequestFilter() {

    @Throws(ServletException::class, IOException::class)
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val requestId = resolveRequestId(request.getHeader(HEADER))

        MDC.put(MDC_KEY, requestId)
        response.setHeader(HEADER, requestId)
        try {
            filterChain.doFilter(request, response)
        } finally {
            MDC.remove(MDC_KEY)
        }
    }

    private fun resolveRequestId(headerValue: String?): String {
        val candidate = headerValue?.trim(' ', '\t')
        if (candidate != null && CANONICAL_UUID_REGEX.matches(candidate)) {
            return candidate.lowercase(Locale.ROOT)
        }
        return UUID.randomUUID().toString()
    }

    companion object {
        const val HEADER = "X-Request-Id"
        const val MDC_KEY = "requestId"
        const val FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 10
        internal val CANONICAL_UUID_REGEX = Regex(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
        )
    }
}
