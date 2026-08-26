package com.boardbuddy.boardbuddyserver.account.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class SchoolEmailVerificationConfiguration {
    @Bean
    @ConditionalOnMissingBean(SchoolEmailVerificationSender::class)
    fun unconfiguredSchoolEmailVerificationSender(): SchoolEmailVerificationSender {
        return object : SchoolEmailVerificationSender {
            override fun isConfigured(): Boolean {
                return false
            }

            override fun send(
                email: String,
                schoolName: String,
                code: String,
                activationLink: String,
                expiresInSeconds: Long
            ) {
                throw SchoolEmailVerificationUnavailableException(
                    "School email verification sender is not configured"
                )
            }
        }
    }
}
