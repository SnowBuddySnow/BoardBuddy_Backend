package com.boardbuddy.boardbuddyserver.common.config

import io.sentry.SentryEvent
import io.sentry.SentryOptions
import io.sentry.protocol.Mechanism
import io.sentry.protocol.OperatingSystem
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryRuntime
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import org.slf4j.MDC
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Reconstructs a brand-new, strictly allowlisted [SentryEvent] inside `beforeSend` so PII,
 * tokens, threads, loaded modules, absolute paths, frame locals/registers, and arbitrary upstream
 * tags/transactions/fingerprints/contexts never leave the backend.
 *
 * Framework-captured exceptions remain useful through their event metadata, exception types,
 * modules, reconstructed stack traces, mechanism type/handled flag, safe runtime/OS name+version
 * contexts, and strictly validated UUID request correlation ID. Log-derived events are discarded
 * to avoid duplicate/flooding issues; logs are collected separately.
 */
@Configuration
class GlitchTipConfiguration {

    @Bean
    fun glitchTipBeforeSendCallback(): SentryOptions.BeforeSendCallback =
        SentryOptions.BeforeSendCallback { event, _ ->
            if (event.logger != null) {
                null
            } else {
                SentryEvent().apply {
                    eventId = event.eventId
                    timestamp = event.timestamp
                    level = event.level
                    environment = event.environment
                    release = event.release
                    platform = event.platform

                    validRequestId(MDC.get(REQUEST_ID_KEY))?.let { requestId ->
                        setTag(REQUEST_ID_KEY, requestId)
                    }

                    sanitizeRuntime(event.contexts.runtime)?.let { contexts.setRuntime(it) }
                    sanitizeOperatingSystem(event.contexts.operatingSystem)?.let { contexts.setOperatingSystem(it) }

                    event.exceptions?.let { originalExceptions ->
                        exceptions = originalExceptions.map(::reconstructException)
                    }
                }
            }
        }

    private fun reconstructException(original: SentryException): SentryException =
        SentryException().apply {
            type = original.type
            module = original.module
            value = REDACTED_EXCEPTION_VALUE
            mechanism = original.mechanism?.let { existing ->
                Mechanism().apply {
                    type = existing.type
                    isHandled = existing.isHandled
                }
            }
            stacktrace = reconstructStackTrace(original.stacktrace)
        }

    private fun reconstructStackTrace(original: SentryStackTrace?): SentryStackTrace? {
        if (original == null) return null
        val reconstructedFrames = original.frames?.map { frame ->
            SentryStackFrame().apply {
                module = frame.module
                filename = frame.filename
                function = frame.function
                lineno = frame.lineno
                colno = frame.colno
                isInApp = frame.isInApp
            }
        }
        return SentryStackTrace(reconstructedFrames)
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

    private fun validRequestId(raw: String?): String? =
        raw?.takeIf { STRICT_LOWERCASE_UUID.matches(it) }

    companion object {
        const val REQUEST_ID_KEY = "requestId"
        const val REDACTED_EXCEPTION_VALUE = "[redacted]"
        private val STRICT_LOWERCASE_UUID =
            Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    }
}
