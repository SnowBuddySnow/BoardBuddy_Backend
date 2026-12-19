package com.boardbuddy.boardbuddyserver.common.logging

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.rolling.RollingFileAppender
import ch.qos.logback.core.rolling.SizeAndTimeBasedRollingPolicy
import ch.qos.logback.core.util.FileSize

/**
 * RollingFileAppender that activates only when `file` (from `logging.file.name`) is configured.
 *
 * Keeps local, test, and CI runs completely console-only without creating stray files or emitting
 * Logback startup errors, while preserving bounded rolling-file retention when `LOGGING_FILE_NAME`
 * is set in staging and production containers.
 */
class OptionalRollingFileAppender : RollingFileAppender<ILoggingEvent>() {

    var maxFileSize: String = "10MB"
    var maxHistory: Int = 7
    var totalSizeCap: String = "200MB"
    var cleanHistoryOnStart: Boolean = true
    var fileNamePattern: String = ""

    @Volatile
    private var fileEnabled: Boolean = false

    override fun start() {
        val targetFile = rawFileProperty()?.trim()
        if (targetFile.isNullOrEmpty() || targetFile.endsWith("_IS_UNDEFINED")) {
            fileEnabled = false
            return
        }

        val resolvedPattern = fileNamePattern.trim().ifEmpty { "$targetFile.%d{yyyy-MM-dd}.%i.gz" }
        val policy = SizeAndTimeBasedRollingPolicy<ILoggingEvent>().apply {
            this.context = this@OptionalRollingFileAppender.context
            setParent(this@OptionalRollingFileAppender)
            this.fileNamePattern = resolvedPattern
            setMaxFileSize(FileSize.valueOf(this@OptionalRollingFileAppender.maxFileSize))
            this.maxHistory = this@OptionalRollingFileAppender.maxHistory
            setTotalSizeCap(FileSize.valueOf(this@OptionalRollingFileAppender.totalSizeCap))
            this.isCleanHistoryOnStart = this@OptionalRollingFileAppender.cleanHistoryOnStart
            start()
        }
        rollingPolicy = policy
        fileEnabled = true
        super.start()
    }

    override fun stop() {
        fileEnabled = false
        super.stop()
    }

    override fun doAppend(eventObject: ILoggingEvent?) {
        if (!fileEnabled) return
        super.doAppend(eventObject)
    }
}
