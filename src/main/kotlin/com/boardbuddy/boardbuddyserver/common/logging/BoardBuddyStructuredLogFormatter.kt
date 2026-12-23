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
 * redacted prior to JSON serialization and bounded to at most 720 UTF-8 bytes (including the
 * trailing newline) so WARN/ERROR lines retain 48B of headroom below Grafana Alloy's 768B drop
 * limit without corrupting JSON or multi-byte characters.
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

    private data class MinimalLogRecord(
        val timestamp: String,
        val level: String
    )

    private val normalizedEnvironment = normalizeAsciiBound(environment, MAX_ENVIRONMENT_LENGTH)
    private val normalizedRevision = normalizeAsciiBound(revision, MAX_REVISION_LENGTH)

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

    private val minimalWriter: JsonWriter<MinimalLogRecord> = JsonWriter.of<MinimalLogRecord> { members ->
        members.add("timestamp", MinimalLogRecord::timestamp)
        members.add("level", MinimalLogRecord::level)
    }.withNewLineAtEnd()

    override fun format(event: ILoggingEvent): String {
        val timestamp = Instant.ofEpochMilli(event.timeStamp).toString()
        val level = normalizeLevel(event.level?.levelStr)
        val record = StructuredLogRecord(
            timestamp = timestamp,
            level = level,
            logger = abbreviateLogger(event.loggerName),
            message = redactSensitive(sanitizeSingleLine(event.formattedMessage.orEmpty())),
            requestId = normalizeRequestId(event.mdcPropertyMap?.get(RequestIdFilter.MDC_KEY)),
            environment = normalizedEnvironment,
            revision = normalizedRevision,
            exception = formatConciseException(event.throwableProxy)
        )

        val initial = writer.writeToString(record)
        val candidate = if (utf8ByteSize(initial) <= MAX_LOG_LINE_BYTES) {
            initial
        } else {
            fitWithinByteBudget(record)
        }
        return ensureByteBudget(candidate, timestamp, level)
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

        // 3. Safeguard for unusually long logger names when even empty message overflows.
        val emptyMessageRecord = current.copy(message = "")
        val emptyMessageJson = writer.writeToString(emptyMessageRecord)
        if (utf8ByteSize(emptyMessageJson) <= MAX_LOG_LINE_BYTES) {
            return emptyMessageJson
        }
        return fitStringField(emptyMessageRecord.logger) { candidate ->
            writer.writeToString(emptyMessageRecord.copy(logger = candidate))
        } ?: writer.writeToString(emptyMessageRecord.copy(logger = ""))
    }

    private fun ensureByteBudget(rendered: String, timestamp: String, level: String): String {
        if (utf8ByteSize(rendered) <= MAX_LOG_LINE_BYTES) {
            return rendered
        }
        val minimal = minimalWriter.writeToString(MinimalLogRecord(timestamp, level))
        if (utf8ByteSize(minimal) <= MAX_LOG_LINE_BYTES) {
            return minimal
        }
        return ULTIMATE_FALLBACK_LINE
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
        const val MAX_LOG_LINE_BYTES = 720
        const val MAX_ENVIRONMENT_LENGTH = 24
        const val MAX_REVISION_LENGTH = 40
        private const val DEFAULT_VALUE = "local"
        private const val TRUNCATION_SUFFIX = "..."
        private const val MAX_LOGGER_LENGTH = 40
        private const val MAX_STACK_FRAMES = 3
        private const val MAX_EXCEPTION_LENGTH = 280
        private const val MAX_SECRET_KEY_LENGTH = 64
        private const val ULTIMATE_FALLBACK_LINE = "{\"timestamp\":\"1970-01-01T00:00:00Z\",\"level\":\"ERROR\"}\n"

        private val ALLOWED_LEVELS = setOf("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL")
        private val STRICT_LOWERCASE_UUID_REGEX = Regex(
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"
        )

        private val SENSITIVE_JSON_KEY_REGEX = Regex(
            """(?i)^(?:authorization|cookie|set-cookie|email|phone|mobile|user_?id|account_?id|session_?id|[A-Za-z0-9_-]*(?:password|passwd|secret|token|api_?key)[A-Za-z0-9_-]*)$"""
        )
        private val AUTH_SCHEME_TOKEN_REGEX = Regex(
            """(?i)\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]+"""
        )
        private val QUERY_SECRET_REGEX = Regex(
            """(?i)\b([A-Za-z0-9_-]*(?:password|passwd|secret|token|api_?key)[A-Za-z0-9_-]*|code|state)=(?:"[^"\r\n]*"?|'[^'\r\n]*'?|[^&\s,;"}\\]+)"""
        )
        private val PHONE_REGEX = Regex(
            """(?:\+82[- ]?|0)(?:1[016789]|70)[- ]?[0-9]{3,4}[- ]?[0-9]{4}"""
        )
        private val IDENTIFIER_KV_REGEX = Regex(
            """(?i)\b((?:email|phone|mobile|user(?:_?id)?|account(?:_?id)?|session(?:_?id)?)\s*[:=]\s*)(?:"[^"\r\n]*"?|'[^'\r\n]*'?|[^,;\s"}\\]+)"""
        )
        private val IPV4_REGEX = Regex(
            """\b(?:[0-9]{1,3}\.){3}[0-9]{1,3}\b"""
        )
        private val HEADER_SECRET_KV_REGEX = Regex(
            """(?i)\b((?:authorization|cookie|set-cookie)\s*[:=]\s*)[^\r\n"}\\]+"""
        )
        private val SECRET_KV_REGEX = Regex(
            """(?i)\b([A-Za-z0-9_-]*(?:password|passwd|secret|token|api_?key)[A-Za-z0-9_-]*\s*[:=]\s*)(?:"[^"\r\n]*"?|'[^'\r\n]*'?|[^,;\s"}\\]+)"""
        )

        internal fun utf8ByteSize(text: String): Int = text.toByteArray(StandardCharsets.UTF_8).size

        internal fun normalizeAsciiBound(raw: String?, maxLength: Int): String {
            if (raw.isNullOrBlank()) return DEFAULT_VALUE
            val cleaned = buildString(minOf(raw.length, maxLength)) {
                for (ch in raw.trim()) {
                    if (ch in '!'..'~' && ch != '"' && ch != '\\') {
                        append(ch)
                        if (length >= maxLength) break
                    }
                }
            }
            return cleaned.ifEmpty { DEFAULT_VALUE }
        }

        internal fun normalizeRequestId(raw: String?): String? =
            raw?.takeIf { STRICT_LOWERCASE_UUID_REGEX.matches(it) }

        internal fun normalizeLevel(raw: String?): String =
            raw?.takeIf { it in ALLOWED_LEVELS } ?: "INFO"

        internal fun redactSensitive(text: String): String {
            if (text.isEmpty()) return text
            var redacted = redactJsonSecrets(text)
            redacted = redactQuotedKvSecrets(redacted)
            redacted = AUTH_SCHEME_TOKEN_REGEX.replace(redacted) { match ->
                "${match.groupValues[1]} [REDACTED]"
            }
            redacted = QUERY_SECRET_REGEX.replace(redacted) { match ->
                "${match.groupValues[1]}=[REDACTED]"
            }
            redacted = redactEmailsLinear(redacted)
            redacted = PHONE_REGEX.replace(redacted, "[REDACTED_PHONE]")
            redacted = IDENTIFIER_KV_REGEX.replace(redacted) { match ->
                "${match.groupValues[1]}[REDACTED]"
            }
            redacted = IPV4_REGEX.replace(redacted, "[REDACTED_IP]")
            redacted = HEADER_SECRET_KV_REGEX.replace(redacted) { match ->
                "${match.groupValues[1]}[REDACTED]"
            }
            redacted = SECRET_KV_REGEX.replace(redacted) { match ->
                "${match.groupValues[1]}[REDACTED]"
            }
            return redacted
        }

        /**
         * Linear O(n), zero-recursion scanner for quoted key-value secrets such as
         * `password="one \"two\""`, `accessToken = 'foo bar'`, or unterminated `password="secret`.
         */
        internal fun redactQuotedKvSecrets(text: String): String {
            if ('"' !in text && '\'' !in text) return text
            val len = text.length
            val out = StringBuilder(len)
            var i = 0
            while (i < len) {
                if (isKvKeyStart(text, i)) {
                    val nextIdx = tryRedactQuotedKv(text, i, out)
                    if (nextIdx != -1) {
                        i = nextIdx
                        continue
                    }
                }
                out.append(text[i])
                i++
            }
            return out.toString()
        }

        private fun isKvKeyStart(text: String, idx: Int): Boolean {
            val ch = text[idx]
            if (!(ch in 'A'..'Z' || ch in 'a'..'z' || ch == '_')) return false
            if (idx == 0) return true
            val prev = text[idx - 1]
            return !(prev in 'A'..'Z' || prev in 'a'..'z' || prev in '0'..'9' || prev == '_' || prev == '-')
        }

        private fun tryRedactQuotedKv(text: String, keyStart: Int, out: StringBuilder): Int {
            val len = text.length
            var keyEnd = keyStart
            while (keyEnd < len && keyEnd - keyStart <= MAX_SECRET_KEY_LENGTH) {
                val ch = text[keyEnd]
                if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '_' || ch == '-') {
                    keyEnd++
                } else {
                    break
                }
            }
            if (keyEnd == keyStart) return -1
            val key = text.substring(keyStart, keyEnd)
            val isSensitive = SENSITIVE_JSON_KEY_REGEX.matches(key) ||
                key.equals("code", ignoreCase = true) ||
                key.equals("state", ignoreCase = true)
            if (!isSensitive) return -1

            var pos = skipWhitespace(text, keyEnd)
            if (pos >= len || (text[pos] != '=' && text[pos] != ':')) return -1
            val sep = text[pos]
            if ((key.equals("code", ignoreCase = true) || key.equals("state", ignoreCase = true)) && sep != '=') {
                return -1
            }
            pos = skipWhitespace(text, pos + 1)
            if (pos >= len) return -1
            val quote = text[pos]
            if (quote != '"' && quote != '\'') return -1

            var v = pos + 1
            while (v < len) {
                val ch = text[v]
                if (ch == '\\' && v + 1 < len) {
                    v += 2
                } else if (ch == quote) {
                    out.append(text, keyStart, pos)
                    out.append(quote).append("[REDACTED]").append(quote)
                    return v + 1
                } else if (ch == '\r' || ch == '\n') {
                    out.append(text, keyStart, pos)
                    out.append(quote).append("[REDACTED]").append(quote)
                    return v
                } else {
                    v++
                }
            }
            out.append(text, keyStart, pos)
            out.append(quote).append("[REDACTED]").append(quote)
            return len
        }

        /**
         * Linear O(n), zero-recursion scanner for JSON (`"key":"value"`) and escaped-JSON
         * (`\"key\":\"value\"`) secret string values. Replaces backtracking regex alternation so
         * 10,000+ character token values never trigger JVM regex [StackOverflowError].
         */
        internal fun redactJsonSecrets(text: String): String {
            if ('"' !in text) return text
            val len = text.length
            val out = StringBuilder(len)
            var i = 0
            while (i < len) {
                if (text[i] == '\\' && i + 1 < len && text[i + 1] == '"' && !isPrecededByOddBackslashes(text, i)) {
                    val nextIdx = tryRedactEscapedJsonPair(text, i, out)
                    if (nextIdx != -1) {
                        i = nextIdx
                        continue
                    }
                }
                if (text[i] == '"' && !isPrecededByOddBackslashes(text, i)) {
                    val nextIdx = tryRedactJsonPair(text, i, out)
                    if (nextIdx != -1) {
                        i = nextIdx
                        continue
                    }
                }
                out.append(text[i])
                i++
            }
            return out.toString()
        }

        private fun tryRedactJsonPair(text: String, startQuote: Int, out: StringBuilder): Int {
            val len = text.length
            val keyStart = startQuote + 1
            var keyEnd = keyStart
            while (keyEnd < len && keyEnd - keyStart <= MAX_SECRET_KEY_LENGTH) {
                val ch = text[keyEnd]
                if (ch == '"') break
                if (ch == '\\' || ch.isWhitespace()) return -1
                keyEnd++
            }
            if (keyEnd >= len || text[keyEnd] != '"') return -1
            val key = text.substring(keyStart, keyEnd)
            if (!SENSITIVE_JSON_KEY_REGEX.matches(key)) return -1

            var pos = skipWhitespace(text, keyEnd + 1)
            if (pos >= len || text[pos] != ':') return -1
            pos = skipWhitespace(text, pos + 1)
            if (pos >= len || text[pos] != '"') return -1

            var v = pos + 1
            while (v < len) {
                val ch = text[v]
                if (ch == '\\') {
                    v += 2
                } else if (ch == '"') {
                    out.append('"').append(key).append("\":\"[REDACTED]\"")
                    return v + 1
                } else {
                    v++
                }
            }
            // Unterminated/truncated JSON secret value: redact through remaining input.
            out.append('"').append(key).append("\":\"[REDACTED]\"")
            return len
        }

        private fun tryRedactEscapedJsonPair(text: String, startSlash: Int, out: StringBuilder): Int {
            val len = text.length
            val keyStart = startSlash + 2
            var keyEnd = keyStart
            while (keyEnd + 1 < len && keyEnd - keyStart <= MAX_SECRET_KEY_LENGTH) {
                val ch = text[keyEnd]
                if (ch == '\\' && text[keyEnd + 1] == '"') break
                if (ch == '\\' || ch == '"' || ch.isWhitespace()) return -1
                keyEnd++
            }
            if (keyEnd + 1 >= len || text[keyEnd] != '\\' || text[keyEnd + 1] != '"') return -1
            val key = text.substring(keyStart, keyEnd)
            if (!SENSITIVE_JSON_KEY_REGEX.matches(key)) return -1

            var pos = skipWhitespace(text, keyEnd + 2)
            if (pos >= len || text[pos] != ':') return -1
            pos = skipWhitespace(text, pos + 1)
            if (pos + 1 >= len || text[pos] != '\\' || text[pos + 1] != '"') return -1

            var v = pos + 2
            while (v < len) {
                val ch = text[v]
                if (ch == '"') return -1
                if (ch == '\\') {
                    var bs = 0
                    while (v < len && text[v] == '\\') {
                        bs++
                        v++
                    }
                    if (v < len && text[v] == '"') {
                        if (bs % 2 == 0) return -1
                        if (bs % 4 == 1) {
                            out.append("\\\"").append(key).append("\\\":\\\"[REDACTED]\\\"")
                            return v + 1
                        }
                        v++
                    } else if (v < len) {
                        v++
                    }
                } else {
                    v++
                }
            }
            // Unterminated/truncated escaped-JSON secret value: redact through remaining input.
            out.append("\\\"").append(key).append("\\\":\\\"[REDACTED]\\\"")
            return len
        }

        /**
         * Linear O(n) `@`-anchored email scanner avoiding quadratic regex backtracking on long
         * unmatched ASCII strings without `@`.
         */
        internal fun redactEmailsLinear(text: String): String {
            if ('@' !in text) return text
            val len = text.length
            val out = StringBuilder(len)
            var cursor = 0
            var search = 0
            while (search < len) {
                val at = text.indexOf('@', search)
                if (at == -1) break
                var localStart = at
                while (localStart > cursor && isEmailLocalChar(text[localStart - 1])) {
                    localStart--
                }
                var domainEnd = at + 1
                while (domainEnd < len && isEmailDomainChar(text[domainEnd])) {
                    domainEnd++
                }
                while (domainEnd > at + 1 && text[domainEnd - 1] == '.') {
                    domainEnd--
                }
                val domain = text.substring(at + 1, domainEnd)
                val dot = domain.lastIndexOf('.')
                val validLocal = at > localStart
                val validDomain = dot > 0 && domain.length - dot - 1 >= 2 &&
                    domain.substring(dot + 1).all { it in 'A'..'Z' || it in 'a'..'z' }
                if (validLocal && validDomain) {
                    out.append(text, cursor, localStart)
                    out.append("[REDACTED_EMAIL]")
                    cursor = domainEnd
                    search = domainEnd
                } else {
                    search = at + 1
                }
            }
            if (cursor == 0) return text
            out.append(text, cursor, len)
            return out.toString()
        }

        private fun isEmailLocalChar(ch: Char): Boolean =
            ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '.' || ch == '_' || ch == '%' || ch == '+' || ch == '-'

        private fun isEmailDomainChar(ch: Char): Boolean =
            ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '.' || ch == '-'

        private fun isPrecededByOddBackslashes(text: String, index: Int): Boolean {
            var count = 0
            var idx = index - 1
            while (idx >= 0 && text[idx] == '\\') {
                count++
                idx--
            }
            return (count and 1) == 1
        }

        private fun skipWhitespace(text: String, start: Int): Int {
            var pos = start
            while (pos < text.length && text[pos].isWhitespace()) {
                pos++
            }
            return pos
        }

        internal fun abbreviateLogger(loggerName: String?): String {
            if (loggerName.isNullOrBlank()) return "root"
            if (loggerName.codePointCount(0, loggerName.length) <= MAX_LOGGER_LENGTH) return loggerName
            val parts = loggerName.split('.')
            if (parts.size <= 1) return loggerName
            val abbreviated = buildString {
                for (i in 0 until parts.lastIndex) {
                    if (parts[i].isNotEmpty()) {
                        appendCodePoint(parts[i].codePointAt(0))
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
                val msg = redactSensitive(sanitizeSingleLine(throwable.message.orEmpty()))
                if (msg.isNotEmpty()) {
                    append(": ")
                    append(msg)
                }
            }
            parts.add(header)

            val rootCause = findRootCause(throwable)
            if (rootCause != null && rootCause !== throwable) {
                val rootMsg = redactSensitive(sanitizeSingleLine(rootCause.message.orEmpty()))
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

            val combined = redactSensitive(parts.joinToString(" | "))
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
