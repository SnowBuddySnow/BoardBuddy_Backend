package com.boardbuddy.boardbuddyserver.common.logging

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.IThrowableProxy
import com.boardbuddy.boardbuddyserver.common.filter.RequestIdFilter
import org.springframework.boot.json.JsonWriter
import org.springframework.boot.logging.structured.StructuredLogFormatter
import org.springframework.core.env.Environment
import java.time.Instant

/**
 * Zero-dependency Spring Boot 4 [StructuredLogFormatter] that emits compact, single-line JSON logs
 * compatible with Grafana Alloy's line-size and WARN/ERROR filters.
 */
class BoardBuddyStructuredLogFormatter(
    environment: String,
    revision: String
) : StructuredLogFormatter<ILoggingEvent> {

    constructor(springEnvironment: Environment) : this(
        environment = springEnvironment.getProperty("OBSERVABILITY_ENVIRONMENT")
            ?.takeIf(String::isNotBlank)
            ?: springEnvironment.getProperty("sentry.environment")
                ?.takeIf(String::isNotBlank)
            ?: DEFAULT_VALUE,
        revision = springEnvironment.getProperty("APP_REVISION")
            ?.takeIf(String::isNotBlank)
            ?: springEnvironment.getProperty("boardbuddy.build.revision")
                ?.takeIf(String::isNotBlank)
            ?: DEFAULT_VALUE
    )

    private val normalizedEnvironment = environment.trim().ifBlank { DEFAULT_VALUE }
    private val normalizedRevision = revision.trim().ifBlank { DEFAULT_VALUE }

    private val writer: JsonWriter<ILoggingEvent> = JsonWriter.of<ILoggingEvent> { members ->
        members.add("timestamp") { event: ILoggingEvent -> Instant.ofEpochMilli(event.timeStamp).toString() }
        members.add("level") { event: ILoggingEvent -> event.level?.levelStr ?: "INFO" }
        members.add("logger") { event: ILoggingEvent -> abbreviateLogger(event.loggerName) }
        members.add("message") { event: ILoggingEvent -> sanitizeSingleLine(event.formattedMessage.orEmpty()) }
        members.add("requestId") { event: ILoggingEvent ->
            event.mdcPropertyMap?.get(RequestIdFilter.MDC_KEY)?.takeIf { it.isNotBlank() }
        }.whenNotNull()
        members.add("environment", normalizedEnvironment)
        members.add("revision", normalizedRevision)
        members.add("exception") { event: ILoggingEvent -> formatConciseException(event.throwableProxy) }
            .whenNotNull()
    }.withNewLineAtEnd()

    override fun format(event: ILoggingEvent): String = writer.writeToString(event)

    companion object {
        private const val DEFAULT_VALUE = "local"
        private const val MAX_LOGGER_LENGTH = 40
        private const val MAX_STACK_FRAMES = 3
        private const val MAX_EXCEPTION_LENGTH = 280

        internal fun abbreviateLogger(loggerName: String?): String {
            if (loggerName.isNullOrBlank()) return "root"
            if (loggerName.length <= MAX_LOGGER_LENGTH) return loggerName
            val parts = loggerName.split('.')
            if (parts.size <= 1) return loggerName
            val abbreviated = buildString {
                for (i in 0 until parts.lastIndex) {
                    if (parts[i].isNotEmpty()) {
                        append(parts[i][0])
                        append('.')
                    }
                }
                append(parts.last())
            }
            return abbreviated
        }

        internal fun formatConciseException(throwable: IThrowableProxy?): String? {
            if (throwable == null) return null
            val parts = mutableListOf<String>()
            val header = buildString {
                append(throwable.className)
                val msg = sanitizeSingleLine(throwable.message.orEmpty())
                if (msg.isNotEmpty()) {
                    append(": ")
                    append(msg)
                }
            }
            parts.add(header)

            val rootCause = findRootCause(throwable)
            if (rootCause != null && rootCause !== throwable) {
                val rootMsg = sanitizeSingleLine(rootCause.message.orEmpty())
                val rootSummary = if (rootMsg.isNotEmpty()) {
                    "caused by ${rootCause.className}: $rootMsg"
                } else {
                    "caused by ${rootCause.className}"
                }
                parts.add(rootSummary)
            }

            val frames = throwable.stackTraceElementProxyArray
                ?.take(MAX_STACK_FRAMES)
                ?.map { it.steAsString.removePrefix("at ") }
                .orEmpty()
            if (frames.isNotEmpty()) {
                parts.add("at ${frames.joinToString(" <- ")}")
            }

            val combined = parts.joinToString(" | ")
            return if (combined.length <= MAX_EXCEPTION_LENGTH) {
                combined
            } else {
                combined.take(MAX_EXCEPTION_LENGTH - 3) + "..."
            }
        }

        private fun findRootCause(throwable: IThrowableProxy): IThrowableProxy? {
            var current = throwable
            var depth = 0
            while (current.cause != null && depth < 10) {
                current = current.cause
                depth++
            }
            return current
        }

        private fun sanitizeSingleLine(text: String): String =
            text.replace("\r\n", " ")
                .replace('\r', ' ')
                .replace('\n', ' ')
                .trim()
    }
}
