package com.boardbuddy.boardbuddyserver.common.config

import io.sentry.SentryOptions
import org.slf4j.MDC
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Keeps authentication, request, breadcrumb, extra, and exception message payloads out of
 * error reports sent to GlitchTip.
 *
 * Framework-captured exceptions remain useful through their exception types, modules,
 * stack traces, release, environment, runtime/OS contexts, and strictly validated UUID
 * request correlation ID. Log-derived events are discarded to avoid duplicate/flooding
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
                event.breadcrumbs = null
                event.message = null
                event.extras?.clear()
                event.setExtras(null)
                event.unknown = null

                val runtime = event.contexts.runtime
                val operatingSystem = event.contexts.operatingSystem
                event.contexts.clear()
                runtime?.let { event.contexts.setRuntime(it) }
                operatingSystem?.let { event.contexts.setOperatingSystem(it) }

                event.exceptions?.forEach { exception ->
                    exception.value = REDACTED_EXCEPTION_VALUE
                    exception.unknown = null
                    exception.stacktrace?.frames?.forEach { frame ->
                        frame.vars = null
                    }
                }
                event.threads?.forEach { thread ->
                    thread.stacktrace?.frames?.forEach { frame ->
                        frame.vars = null
                    }
                }

                event.removeTag(REQUEST_ID_KEY)
                validRequestId(MDC.get(REQUEST_ID_KEY))?.let { requestId ->
                    event.setTag(REQUEST_ID_KEY, requestId)
                }
                event
            }
        }

    private fun validRequestId(raw: String?): String? =
        raw?.takeIf { STRICT_LOWERCASE_UUID.matches(it) }

    companion object {
        const val REQUEST_ID_KEY = "requestId"
        const val REDACTED_EXCEPTION_VALUE = "[redacted]"
        private val STRICT_LOWERCASE_UUID =
            Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }
}
