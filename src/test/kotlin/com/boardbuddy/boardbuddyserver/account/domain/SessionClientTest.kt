package com.boardbuddy.boardbuddyserver.account.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class SessionClientTest {
    @Test
    fun `only an explicit native header marks a native session`() {
        assertThat(SessionClient.fromHeader("native")).isEqualTo(SessionClient.NATIVE)
        assertThat(SessionClient.fromHeader(" Native ")).isEqualTo(SessionClient.NATIVE)
        assertThat(SessionClient.fromHeader(null)).isEqualTo(SessionClient.WEB)
        assertThat(SessionClient.fromHeader("")).isEqualTo(SessionClient.WEB)
        assertThat(SessionClient.fromHeader("web")).isEqualTo(SessionClient.WEB)
        assertThat(SessionClient.fromHeader("native-ish")).isEqualTo(SessionClient.WEB)
    }
}
