package com.boardbuddy.boardbuddyserver.common.config

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.ZoneId

class ClockConfigTest {

    @Test
    fun applicationClockUsesSeoulTimeRegardlessOfServerTimezone() {
        assertThat(ClockConfig().clock().zone).isEqualTo(ZoneId.of("Asia/Seoul"))
    }
}
