package com.boardbuddy.boardbuddyserver.support

import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.springframework.test.context.DynamicPropertyRegistry

class IntegrationMySqlTest {
    private fun fixture(values: Map<String, String>) = IntegrationMySql("guard", values::get)
    private val registry: DynamicPropertyRegistry = mock()

    @Test
    fun partialNativeConfigurationFailsBeforeAnyConnection() {
        assertThatThrownBy { fixture(mapOf("BOARD_BUDDY_TEST_MYSQL_PORT" to "43187")).register(registry) }
            .isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("all three runner variables")
    }

    @Test
    fun normalMySqlServicePortIsNeverAcceptedAsDisposable() {
        assertThatThrownBy { fixture(mapOf("BOARD_BUDDY_TEST_MYSQL_PORT" to "3306",
            "BOARD_BUDDY_TEST_MYSQL_DIRECTORY" to "/tmp", "BOARD_BUDDY_TEST_MYSQL_PASSWORD" to "synthetic"))
            .register(registry) }
            .isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("dedicated high port")
    }

    @Test
    fun nonDisposableDataDirectoryFailsBeforeAnyConnection() {
        assertThatThrownBy { fixture(mapOf("BOARD_BUDDY_TEST_MYSQL_PORT" to "43187",
            "BOARD_BUDDY_TEST_MYSQL_DIRECTORY" to "/tmp", "BOARD_BUDDY_TEST_MYSQL_PASSWORD" to "synthetic"))
            .register(registry) }
            .isInstanceOf(IllegalArgumentException::class.java).hasMessageContaining("temporary data directory")
    }
}
