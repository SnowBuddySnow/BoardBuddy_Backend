package com.boardbuddy.boardbuddyserver.common.filter

import jakarta.servlet.FilterChain
import jakarta.servlet.ServletException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.util.StringUtils
import org.springframework.web.filter.OncePerRequestFilter
import java.io.IOException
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
        val candidate = headerValue?.trim()
        if (!StringUtils.hasText(candidate) || candidate!!.length > MAX_REQUEST_ID_LENGTH) {
            return UUID.randomUUID().toString()
        }
        val valid = candidate.all { ch -> ch in '!'..'~' }
        return if (valid) candidate else UUID.randomUUID().toString()
    }

    companion object {
        const val HEADER = "X-Request-Id"
        const val MDC_KEY = "requestId"
        const val FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 10
        private const val MAX_REQUEST_ID_LENGTH = 128
    }
}
