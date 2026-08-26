package com.boardbuddy.boardbuddyserver.common.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock
import java.time.ZoneId

@Configuration
class ClockConfig {

    @Bean
    fun clock(): Clock {
        return Clock.system(APPLICATION_ZONE)
    }

    companion object {
        private val APPLICATION_ZONE = ZoneId.of("Asia/Seoul")
    }
}
