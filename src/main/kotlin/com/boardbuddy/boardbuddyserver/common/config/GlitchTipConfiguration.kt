package com.boardbuddy.boardbuddyserver.common.config

import io.sentry.SentryOptions
import io.sentry.protocol.Mechanism
import io.sentry.protocol.OperatingSystem
import io.sentry.protocol.SentryRuntime
import io.sentry.protocol.SentryStackFrame
import org.slf4j.MDC
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Strips all unapproved metadata from error reports sent to GlitchTip so PII, tokens, and
 * arbitrary upstream tags/transactions/fingerprints/contexts never leave the backend.
 *
 * Framework-captured exceptions remain useful through their exception types, modules,
 * redacted stack traces, mechanism type/handled flag, release, environment, safe runtime/OS
 * name+version contexts, and strictly validated UUID request correlation ID. Log-derived
 * events are discarded to avoid duplicate/flooding issues; logs are collected separately.
 */
@Configuration
class GlitchTipConfiguration {

    @Bean
    fun glitchTipBeforeSendCallback(): SentryOptions.BeforeSendCallback =
        SentryOptions.BeforeSendCallback { event, _ ->
            if (event.logger != null) {
                null
            } else {
                event.tags?.clear()
                event.tags = null
                event.transaction = null
                event.fingerprints = null
                event.serverName = null
                event.dist = null
                event.user = null
                event.request = null
                event.breadcrumbs = null
                event.message = null
                event.debugMeta = null
                event.extras?.clear()
                event.setExtras(null)
                event.unknown = null

                val safeRuntime = sanitizeRuntime(event.contexts.runtime)
                val safeOperatingSystem = sanitizeOperatingSystem(event.contexts.operatingSystem)
                event.contexts.clear()
                safeRuntime?.let { event.contexts.setRuntime(it) }
                safeOperatingSystem?.let { event.contexts.setOperatingSystem(it) }

                event.exceptions?.forEach { exception ->
                    exception.value = REDACTED_EXCEPTION_VALUE
                    exception.unknown = null
                    exception.mechanism = exception.mechanism?.let { existing ->
                        Mechanism().apply {
                            type = existing.type
                            isHandled = existing.isHandled
                        }
                    }
                    exception.stacktrace?.let { stacktrace ->
                        stacktrace.unknown = null
                        stacktrace.frames?.forEach(::scrubFrame)
                    }
                }
                event.threads?.forEach { thread ->
                    thread.unknown = null
                    thread.heldLocks = null
                    thread.stacktrace?.let { stacktrace ->
                        stacktrace.unknown = null
                        stacktrace.frames?.forEach(::scrubFrame)
                    }
                }

                validRequestId(MDC.get(REQUEST_ID_KEY))?.let { requestId ->
                    event.setTag(REQUEST_ID_KEY, requestId)
                }
                event
            }
        }

    private fun sanitizeRuntime(runtime: SentryRuntime?): SentryRuntime? {
        if (runtime == null) return null
        val name = runtime.name
        val version = runtime.version
        if (name == null && version == null) return null
        return SentryRuntime().apply {
            this.name = name
            this.version = version
        }
    }

    private fun sanitizeOperatingSystem(os: OperatingSystem?): OperatingSystem? {
        if (os == null) return null
        val name = os.name
        val version = os.version
        if (name == null && version == null) return null
        return OperatingSystem().apply {
            this.name = name
            this.version = version
        }
    }

    private fun scrubFrame(frame: SentryStackFrame) {
        frame.vars = null
        frame.contextLine = null
        frame.preContext = null
        frame.postContext = null
        frame.unknown = null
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
