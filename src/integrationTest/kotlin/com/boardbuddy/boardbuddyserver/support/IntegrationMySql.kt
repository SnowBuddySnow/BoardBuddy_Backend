package com.boardbuddy.boardbuddyserver.support

import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.datasource.init.ScriptUtils
import org.springframework.test.context.DynamicPropertyRegistry
import org.testcontainers.containers.MySQLContainer
import java.nio.file.Path
import java.sql.DriverManager
import java.util.UUID

/** Each test class gets a private database on its worker's disposable MySQL server. */
class IntegrationMySql(
    private val label: String,
    private val environment: (String) -> String? = System::getenv
) {
    private class Configuration(val url: String, val password: String)
    private val scripts = listOf("10_identity.sql", "20_organization.sql", "30_events.sql",
        "40_reservations.sql", "50_notifications.sql").map { "db/schema/$it" }

    companion object {
        // Testcontainers removes the server when the worker exits. The DBs stay
        // available while Spring still has their application contexts cached.
        private val workerMySql by lazy {
            MySQLContainer("mysql:8.4.10")
                .withUsername("root")
                .withPassword(UUID.randomUUID().toString())
                .apply { start() }
        }
    }

    private val configuration by lazy {
        require(label.matches(Regex("[a-z0-9_]+"))) { "Invalid test database label" }
        // MySQL database identifiers are limited to 64 characters. Keep all 32 UUID digits.
        val name = "bb_test_${label.take(23)}_${UUID.randomUUID().toString().replace("-", "")}"
        val portText = environment("BOARD_BUDDY_TEST_MYSQL_PORT")
        val directoryText = environment("BOARD_BUDDY_TEST_MYSQL_DIRECTORY")
        val password = environment("BOARD_BUDDY_TEST_MYSQL_PASSWORD")
        if (listOf(portText, directoryText, password).all { it == null }) {
            val mysql = workerMySql
            initializeDatabase(mysql.jdbcUrl.substringBefore('?').substringBeforeLast('/') + "/", name, mysql.password)
        } else {
            require(!portText.isNullOrBlank() && !directoryText.isNullOrBlank() && !password.isNullOrBlank()) {
                "Native test MySQL requires all three runner variables; partial configuration is forbidden"
            }
            val port = portText.toIntOrNull()
            require(port != null && port in 10000..65535) { "Native test MySQL requires a dedicated high port" }
            val directory = Path.of(directoryText).toRealPath()
            require(directory.fileName.toString() == "data" &&
                directory.parent.fileName.toString().startsWith("boardbuddy-native-mysql.") &&
                directory.parent.parent == Path.of("/tmp").toRealPath()) {
                "Native test MySQL must use the disposable runner's temporary data directory"
            }
            initializeDatabase("jdbc:mysql://127.0.0.1:$port/", name, password, directory)
        }
    }

    private fun initializeDatabase(base: String, name: String, password: String, directory: Path? = null): Configuration {
        val options = "?serverTimezone=Asia/Seoul&characterEncoding=UTF-8&allowPublicKeyRetrieval=true&useSSL=false"
        DriverManager.getConnection(base + options, "root", password).use { connection ->
            connection.createStatement().use { statement ->
                if (directory != null) {
                    statement.executeQuery("SELECT @@datadir, VERSION()").use { result ->
                        check(result.next())
                        check(Path.of(result.getString(1)).toRealPath() == directory) {
                            "Refusing to initialize a database outside the disposable server"
                        }
                        check(result.getString(2).startsWith("8.4.")) { "Native integration tests require MySQL 8.4" }
                    }
                }
                statement.executeUpdate("CREATE DATABASE `$name` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci")
            }
        }
        val url = base + name + options
        DriverManager.getConnection(url, "root", password).use { connection ->
            scripts.forEach { ScriptUtils.executeSqlScript(connection, ClassPathResource(it)) }
        }
        return Configuration(url, password)
    }

    fun register(registry: DynamicPropertyRegistry) {
        val config = configuration
        registry.add("spring.datasource.url") { config.url }
        registry.add("spring.datasource.username") { "root" }
        registry.add("spring.datasource.password") { config.password }
        registry.add("spring.datasource.driver-class-name") { "com.mysql.cj.jdbc.Driver" }
        registry.add("spring.jpa.hibernate.ddl-auto") { "validate" }
        registry.add("spring.jpa.database-platform") { "org.hibernate.dialect.MySQLDialect" }
        registry.add("spring.jpa.properties.hibernate.dialect") { "org.hibernate.dialect.MySQLDialect" }
        registry.add("boardbuddy.auth.jwt.secret") { "boardbuddy-integration-test-only-secret-at-least-32-chars" }
        registry.add("boardbuddy.auth.phone-verification.solapi.enabled") { "false" }
        registry.add("boardbuddy.auth.school-email-verification.smtp.enabled") { "false" }
        registry.add("management.health.mail.enabled") { "false" }
    }
}
