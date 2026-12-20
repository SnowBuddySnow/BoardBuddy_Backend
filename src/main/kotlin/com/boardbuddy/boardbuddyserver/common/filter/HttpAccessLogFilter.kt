package com.boardbuddy.boardbuddyserver.common.filter

import jakarta.servlet.FilterChain
import jakarta.servlet.ServletException
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.servlet.HandlerMapping
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Emits a compact, PII-safe HTTP access summary after each request completes.
 *
 * Logs only method, matched Spring MVC route pattern (or a fixed safe placeholder such as
 * `<unmatched>`, `<rejected>`, or `<unresolved>` — never the raw request URI or query parameters),
 * HTTP status, duration in milliseconds, and canonical UUID requestId. Headers, cookies, tokens,
 * client IPs, and request/response bodies are never logged.
 */
@Component
@Order(HttpAccessLogFilter.FILTER_ORDER)
class HttpAccessLogFilter internal constructor(
    private val nanoTimeProvider: () -> Long
) : OncePerRequestFilter() {

    @Autowired
    constructor() : this(System::nanoTime)

    private val log = LoggerFactory.getLogger(HttpAccessLogFilter::class.java)

    @Throws(ServletException::class, IOException::class)
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val startNanos = nanoTimeProvider()
        var thrown = false
        try {
            filterChain.doFilter(request, response)
        } catch (ex: Throwable) {
            thrown = true
            throw ex
        } finally {
            val durationMs = TimeUnit.NANOSECONDS.toMillis(maxOf(0L, nanoTimeProvider() - startNanos))
            val status = if (thrown && response.status < HttpServletResponse.SC_INTERNAL_SERVER_ERROR) {
                HttpServletResponse.SC_INTERNAL_SERVER_ERROR
            } else {
                response.status
            }
            val method = sanitizeMethod(request.method)
            val path = resolveLoggedPath(request, status)
            val requestId = MDC.get(RequestIdFilter.MDC_KEY)
                ?: response.getHeader(RequestIdFilter.HEADER)
                ?: "-"

            logSummary(request, method, path, status, durationMs, requestId)
        }
    }

    private fun logSummary(
        request: HttpServletRequest,
        method: String,
        path: String,
        status: Int,
        durationMs: Long,
        requestId: String
    ) {
        when {
            status >= HttpServletResponse.SC_INTERNAL_SERVER_ERROR ->
                log.error(LOG_FORMAT, method, path, status, durationMs, requestId)
            status >= HttpServletResponse.SC_BAD_REQUEST ->
                log.warn(LOG_FORMAT, method, path, status, durationMs, requestId)
            isQuietActuatorRequest(request, path) ->
                log.debug(LOG_FORMAT, method, path, status, durationMs, requestId)
            else ->
                log.info(LOG_FORMAT, method, path, status, durationMs, requestId)
        }
    }

    private fun resolveLoggedPath(request: HttpServletRequest, status: Int): String {
        val matchedPattern = sanitizePattern(
            request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)?.toString()
        )
        if (matchedPattern != null && matchedPattern != CATCH_ALL_PATTERN) {
            return matchedPattern
        }
        return when (status) {
            HttpServletResponse.SC_NOT_FOUND -> UNMATCHED_PATH
            HttpServletResponse.SC_UNAUTHORIZED, HttpServletResponse.SC_FORBIDDEN -> REJECTED_PATH
            else -> UNRESOLVED_PATH
        }
    }

    private fun isQuietActuatorRequest(request: HttpServletRequest, resolvedPath: String): Boolean {
        if (isQuietActuatorPath(resolvedPath)) return true
        val rawUri = request.requestURI?.substringBefore('?')?.substringBefore('#') ?: return false
        return isQuietActuatorPath(rawUri) && !rawUri.contains("..")
    }

    private fun isQuietActuatorPath(path: String): Boolean =
        path == ACTUATOR_HEALTH_PATH ||
            path.startsWith(ACTUATOR_HEALTH_PREFIX) ||
            path == ACTUATOR_PROMETHEUS_PATH

    private fun sanitizePattern(rawPattern: String?): String? {
        if (rawPattern.isNullOrBlank()) return null
        val cleaned = buildString(rawPattern.length) {
            for (ch in rawPattern) {
                if (ch != '\r' && ch != '\n' && ch != '\t') {
                    append(ch)
                }
            }
        }.trim()
        return cleaned.ifBlank { null }
    }

    private fun sanitizeMethod(raw: String?): String =
        if (raw != null && raw in ALLOWED_HTTP_METHODS) raw else UNKNOWN_METHOD

    companion object {
        const val FILTER_ORDER = RequestIdFilter.FILTER_ORDER + 1
        const val UNMATCHED_PATH = "<unmatched>"
        const val REJECTED_PATH = "<rejected>"
        const val UNRESOLVED_PATH = "<unresolved>"
        const val UNKNOWN_METHOD = "UNKNOWN"
        private val ALLOWED_HTTP_METHODS = setOf(
            "GET",
            "POST",
            "PUT",
            "PATCH",
            "DELETE",
            "HEAD",
            "OPTIONS",
            "TRACE"
        )
        private const val CATCH_ALL_PATTERN = "/**"
        private const val ACTUATOR_HEALTH_PATH = "/actuator/health"
        private const val ACTUATOR_HEALTH_PREFIX = "/actuator/health/"
        private const val ACTUATOR_PROMETHEUS_PATH = "/actuator/prometheus"
        private const val LOG_FORMAT = "http_access method={} path={} status={} durationMs={} requestId={}"
    }
}
