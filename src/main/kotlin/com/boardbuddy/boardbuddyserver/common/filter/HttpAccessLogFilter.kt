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
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Emits a compact, PII-safe HTTP access summary after each request completes.
 *
 * Logs only method, URI path (never query parameters), HTTP status, duration in milliseconds,
 * and requestId. Headers, cookies, tokens, client IPs, and request/response bodies are never logged.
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
            val method = sanitizeToken(request.method)
            val path = sanitizePath(request.requestURI)
            val requestId = MDC.get(RequestIdFilter.MDC_KEY)
                ?: response.getHeader(RequestIdFilter.HEADER)
                ?: "-"

            logSummary(method, path, status, durationMs, requestId)
        }
    }

    private fun logSummary(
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
            isQuietActuatorPath(path) ->
                log.debug(LOG_FORMAT, method, path, status, durationMs, requestId)
            else ->
                log.info(LOG_FORMAT, method, path, status, durationMs, requestId)
        }
    }

    private fun isQuietActuatorPath(path: String): Boolean =
        path == ACTUATOR_HEALTH_PATH ||
            path.startsWith(ACTUATOR_HEALTH_PREFIX) ||
            path == ACTUATOR_PROMETHEUS_PATH

    private fun sanitizePath(rawUri: String?): String {
        if (rawUri.isNullOrBlank()) return "/"
        val withoutQuery = rawUri.substringBefore('?').substringBefore('#')
        val cleaned = buildString(withoutQuery.length) {
            for (ch in withoutQuery) {
                if (ch != '\r' && ch != '\n' && ch != '\t') {
                    append(ch)
                }
            }
        }
        return cleaned.ifBlank { "/" }
    }

    private fun sanitizeToken(raw: String?): String {
        if (raw.isNullOrBlank()) return "UNKNOWN"
        return raw.filter { it in '!'..'~' }.ifBlank { "UNKNOWN" }
    }

    companion object {
        const val FILTER_ORDER = RequestIdFilter.FILTER_ORDER + 1
        private const val ACTUATOR_HEALTH_PATH = "/actuator/health"
        private const val ACTUATOR_HEALTH_PREFIX = "/actuator/health/"
        private const val ACTUATOR_PROMETHEUS_PATH = "/actuator/prometheus"
        private const val LOG_FORMAT = "http_access method={} path={} status={} durationMs={} requestId={}"
    }
}
