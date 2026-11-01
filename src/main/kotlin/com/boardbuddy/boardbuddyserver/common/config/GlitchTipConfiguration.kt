package com.boardbuddy.boardbuddyserver.common.config

import io.sentry.SentryOptions
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Keeps authentication and request data out of error reports sent to GlitchTip.
 *
 * Framework-captured exceptions remain useful through their stack traces, release, and environment.
 * Log-derived events are discarded to avoid duplicate/flooding issues; logs are collected separately.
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
                event
            }
        }
}
