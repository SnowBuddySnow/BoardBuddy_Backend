package com.boardbuddy.boardbuddyserver.account.infrastructure;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PhoneVerificationConfiguration {
    @Bean
    @ConditionalOnMissingBean(PhoneVerificationSender.class)
    PhoneVerificationSender unconfiguredPhoneVerificationSender() {
        return (phone, code) -> { throw new PhoneVerificationUnavailableException(
                "Phone verification sender is not configured"); };
    }
}
