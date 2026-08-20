package com.boardbuddy.boardbuddyserver.account.infrastructure;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SchoolEmailVerificationConfiguration {
    @Bean
    @ConditionalOnMissingBean(SchoolEmailVerificationSender.class)
    SchoolEmailVerificationSender unconfiguredSchoolEmailVerificationSender() {
        return (email, school, code, link, ttl) -> {
            throw new SchoolEmailVerificationUnavailableException(
                    "School email verification sender is not configured");
        };
    }
}
