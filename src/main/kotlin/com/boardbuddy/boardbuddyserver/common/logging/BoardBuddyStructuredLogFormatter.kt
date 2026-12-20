package com.boardbuddy.boardbuddyserver.common.logging

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.IThrowableProxy
import com.boardbuddy.boardbuddyserver.common.filter.RequestIdFilter
import org.springframework.boot.json.JsonWriter
import org.springframework.boot.logging.structured.StructuredLogFormatter
import org.springframework.core.env.Environment
import java.nio.charset.StandardCharsets
import java.time.Instant

/**
 * Zero-dependency Spring Boot 4 [StructuredLogFormatter] that emits compact, single-line JSON logs
 * bounded to at most 768 UTF-8 bytes (including the trailing newline) so WARN/ERROR lines stay
 * safely under Grafana Alloy's 768B drop limit without corrupting JSON or multi-byte characters.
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

    private data class StructuredLogRecord(
        val timestamp: String,
        val level: String,
        val logger: String,
        val message: String,
        val requestId: String?,
        val environment: String,
        val revision: String,
        val exception: String?
    )

    private val normalizedEnvironment = environment.trim().ifBlank { DEFAULT_VALUE }
    private val normalizedRevision = revision.trim().ifBlank { DEFAULT_VALUE }

    private val writer: JsonWriter<StructuredLogRecord> = JsonWriter.of<StructuredLogRecord> { members ->
        members.add("timestamp", StructuredLogRecord::timestamp)
        members.add("level", StructuredLogRecord::level)
        members.add("logger", StructuredLogRecord::logger)
        members.add("message", StructuredLogRecord::message)
        members.add("requestId", StructuredLogRecord::requestId).whenNotNull()
        members.add("environment", StructuredLogRecord::environment)
        members.add("revision", StructuredLogRecord::revision)
        members.add("exception", StructuredLogRecord::exception).whenNotNull()
    }.withNewLineAtEnd()

    override fun format(event: ILoggingEvent): String {
        val record = StructuredLogRecord(
            timestamp = Instant.ofEpochMilli(event.timeStamp).toString(),
            level = event.level?.levelStr ?: "INFO",
            logger = abbreviateLogger(event.loggerName),
            message = sanitizeSingleLine(event.formattedMessage.orEmpty()),
            requestId = event.mdcPropertyMap?.get(RequestIdFilter.MDC_KEY)?.takeIf { it.isNotBlank() },
            environment = normalizedEnvironment,
            revision = normalizedRevision,
            exception = formatConciseException(event.throwableProxy)
        )

        val initial = writer.writeToString(record)
        if (utf8ByteSize(initial) <= MAX_LOG_LINE_BYTES) {
            return initial
        }
        return fitWithinByteBudget(record)
    }

    private fun fitWithinByteBudget(record: StructuredLogRecord): String {
        var current = record

        // 1. Shrink exception first while keeping message and all structural fields intact.
        val originalException = current.exception
        if (originalException != null) {
            val withoutException = current.copy(exception = null)
            val withoutExceptionJson = writer.writeToString(withoutException)
            if (utf8ByteSize(withoutExceptionJson) <= MAX_LOG_LINE_BYTES) {
                val fittedException = fitStringField(originalException) { candidate ->
                    writer.writeToString(current.copy(exception = candidate))
                }
                return fittedException ?: withoutExceptionJson
            }
            current = withoutException
        }

        // 2. Shrink message next while preserving structural fields.
        val fittedMessage = fitStringField(current.message) { candidate ->
            writer.writeToString(current.copy(message = candidate))
        }
        if (fittedMessage != null) {
            return fittedMessage
        }

        // 3. Final safeguard for unusually long dotless logger names when even empty message overflows.
        val emptyMessageRecord = current.copy(message = "")
        val emptyMessageJson = writer.writeToString(emptyMessageRecord)
        if (utf8ByteSize(emptyMessageJson) <= MAX_LOG_LINE_BYTES) {
            return emptyMessageJson
        }
        return fitStringField(emptyMessageRecord.logger) { candidate ->
            writer.writeToString(emptyMessageRecord.copy(logger = candidate))
        } ?: writer.writeToString(emptyMessageRecord.copy(logger = ""))
    }

    /**
     * Binary-searches the longest Unicode code-point prefix of [value] (appending `...` when
     * truncated) whose rendered JSON line fits within [MAX_LOG_LINE_BYTES] UTF-8 bytes.
     * Never splits a UTF-16 surrogate pair or a multi-byte UTF-8 sequence.
     */
    private fun fitStringField(value: String, render: (String) -> String): String? {
        val ellipsisOnly = render(TRUNCATION_SUFFIX)
        if (utf8ByteSize(ellipsisOnly) > MAX_LOG_LINE_BYTES) {
            val emptyRendered = render("")
            return if (utf8ByteSize(emptyRendered) <= MAX_LOG_LINE_BYTES) emptyRendered else null
        }

        val totalCodePoints = value.codePointCount(0, value.length)
        var low = 0
        var high = totalCodePoints
        var bestRendered = ellipsisOnly

        while (low <= high) {
            val mid = (low + high) ushr 1
            val endIndex = value.offsetByCodePoints(0, mid)
            val candidate = if (mid == totalCodePoints) {
                value
            } else {
                value.substring(0, endIndex) + TRUNCATION_SUFFIX
            }
            val rendered = render(candidate)
            if (utf8ByteSize(rendered) <= MAX_LOG_LINE_BYTES) {
                bestRendered = rendered
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return bestRendered
    }

    companion object {
        const val MAX_LOG_LINE_BYTES = 768
        private const val DEFAULT_VALUE = "local"
        private const val TRUNCATION_SUFFIX = "..."
        private const val MAX_LOGGER_LENGTH = 40
        private const val MAX_STACK_FRAMES = 3
        private const val MAX_EXCEPTION_LENGTH = 280

        internal fun utf8ByteSize(text: String): Int = text.toByteArray(StandardCharsets.UTF_8).size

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
            return truncateCodePoints(combined, MAX_EXCEPTION_LENGTH)
        }

        private fun truncateCodePoints(text: String, maxCodePoints: Int): String {
            val totalCodePoints = text.codePointCount(0, text.length)
            if (totalCodePoints <= maxCodePoints) return text
            val keepCodePoints = maxOf(0, maxCodePoints - TRUNCATION_SUFFIX.length)
            val endIndex = text.offsetByCodePoints(0, keepCodePoints)
            return text.substring(0, endIndex) + TRUNCATION_SUFFIX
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
