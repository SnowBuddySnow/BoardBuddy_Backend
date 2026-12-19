package com.boardbuddy.boardbuddyserver.common.config

import io.sentry.SentryOptions
import org.slf4j.MDC
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Keeps authentication and request data out of error reports sent to GlitchTip.
 *
 * Framework-captured exceptions remain useful through their stack traces, release, environment,
 * and non-PII request correlation ID. Log-derived events are discarded to avoid duplicate/flooding
 * issues; logs are collected separately.
 */
@Configuration
class GlitchTipConfiguration {

    @Bean
    fun glitchTipBeforeSendCallback(): SentryOptions.BeforeSendCallback =
        SentryOptions.BeforeSendCallback { event, _ ->
            if (event.logger != null) {
                null
            } else {
                event.user = null
                event.request = null
                sanitizeRequestId(MDC.get(REQUEST_ID_KEY))?.let { requestId ->
                    event.setTag(REQUEST_ID_KEY, requestId)
                }
                event
            }
        }

    private fun sanitizeRequestId(raw: String?): String? =
        raw?.replace(CONTROL_CHARS, "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(MAX_REQUEST_ID_LENGTH)

    companion object {
        const val REQUEST_ID_KEY = "requestId"
        const val MAX_REQUEST_ID_LENGTH = 64
        private val CONTROL_CHARS = Regex("\\p{Cntrl}")
    }
}
