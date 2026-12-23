package com.boardbuddy.boardbuddyserver.common.logging

import ch.qos.logback.classic.encoder.PatternLayoutEncoder
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.encoder.EncoderBase
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

/**
 * Selects single-line JSON formatting in staging/production environments and readable pattern
 * formatting (including requestId MDC) in local/test/ci environments without requiring Janino.
 */
class BoardBuddyLogEncoder : EncoderBase<ILoggingEvent>() {

    var environment: String = "local"
    var revision: String = "local"
    var pattern: String = ""
    var charset: Charset = StandardCharsets.UTF_8

    private var structuredFormatter: BoardBuddyStructuredLogFormatter? = null
    private var patternEncoder: PatternLayoutEncoder? = null

    val isStructuredMode: Boolean
        get() = structuredFormatter != null

    override fun start() {
        val normalizedEnv = environment.trim().lowercase()
        if (isStructuredEnvironment(normalizedEnv)) {
            structuredFormatter = BoardBuddyStructuredLogFormatter(
                environment = normalizedEnv,
                revision = revision.trim().ifBlank { "local" }
            )
            patternEncoder = null
        } else {
            structuredFormatter = null
            patternEncoder = PatternLayoutEncoder().apply {
                this.context = this@BoardBuddyLogEncoder.context
                this.pattern = this@BoardBuddyLogEncoder.pattern
                this.charset = this@BoardBuddyLogEncoder.charset
                start()
            }
        }
        super.start()
    }

    override fun stop() {
        patternEncoder?.stop()
        patternEncoder = null
        structuredFormatter = null
        super.stop()
    }

    override fun headerBytes(): ByteArray = patternEncoder?.headerBytes() ?: EMPTY_BYTES

    override fun encode(event: ILoggingEvent): ByteArray {
        structuredFormatter?.let { return it.formatAsBytes(event, charset) }
        return patternEncoder?.encode(event) ?: EMPTY_BYTES
    }

    override fun footerBytes(): ByteArray = patternEncoder?.footerBytes() ?: EMPTY_BYTES

    companion object {
        private val EMPTY_BYTES = ByteArray(0)
        private val STRUCTURED_ENVIRONMENTS = setOf("staging", "production")

        fun isStructuredEnvironment(environment: String?): Boolean =
            environment?.trim()?.lowercase() in STRUCTURED_ENVIRONMENTS
    }
}
