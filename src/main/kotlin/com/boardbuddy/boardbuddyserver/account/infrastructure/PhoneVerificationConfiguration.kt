package com.boardbuddy.boardbuddyserver.account.infrastructure

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class PhoneVerificationConfiguration {
    @Bean
    @ConditionalOnMissingBean(PhoneVerificationSender::class)
    fun unconfiguredPhoneVerificationSender(): PhoneVerificationSender {
        return object : PhoneVerificationSender {
            override fun sendVerificationCode(normalizedPhoneNumber: String, code: String) {
                throw PhoneVerificationUnavailableException("Phone verification sender is not configured")
            }
        }
    }
}
