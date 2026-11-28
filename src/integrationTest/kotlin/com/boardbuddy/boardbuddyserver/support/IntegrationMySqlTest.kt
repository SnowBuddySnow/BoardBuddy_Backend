package com.boardbuddy.boardbuddyserver.support

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.springframework.test.context.DynamicPropertyRegistry
import java.sql.DriverManager
import java.sql.SQLSyntaxErrorException

class IntegrationMySqlTest {
    private fun fixture(values: Map<String, String>) = IntegrationMySql("guard", values::get)
    private val registry: DynamicPropertyRegistry = mock()

    @Test
    fun applicationAccountCannotReadAnotherTestDatabase() {
        fun datasource(label: String): Map<String, String> {
            val properties = mutableMapOf<String, String>()
            IntegrationMySql(label).register { key, value -> properties[key] = value.get().toString() }
            return properties
        }

        val own = datasource("isolated_app")
        val otherDatabase = datasource("isolated_neighbor").getValue("spring.datasource.url")
            .substringBefore('?').substringAfterLast('/')
        DriverManager.getConnection(
            own.getValue("spring.datasource.url"), own.getValue("spring.datasource.username"),
            own.getValue("spring.datasource.password")
        ).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT COUNT(*) FROM accounts").use { result ->
                    assertThat(result.next()).isTrue()
                }
                assertThatThrownBy { statement.executeQuery("SELECT COUNT(*) FROM `$otherDatabase`.accounts") }
                    .isInstanceOf(SQLSyntaxErrorException::class.java)
                    .hasMessageContaining("denied")
            }
        }
    }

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
