package com.boardbuddy.boardbuddyserver.support

import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.datasource.init.ScriptUtils
import org.springframework.test.context.DynamicPropertyRegistry
import org.testcontainers.mysql.MySQLContainer
import java.nio.file.Path
import java.sql.DriverManager
import java.util.UUID

/**
 * Keep one fixture in each MySQL-backed Spring test class's companion object and
 * register it through `@DynamicPropertySource`. The fixture initializes the Atlas
 * schema once in a dedicated database and gives the application a database-scoped account.
 *
 * A worker's MySQL container and its databases live until the worker exits. Cached
 * Spring contexts may still hold their connections after a class finishes. Keep the
 * container and databases available and reset only scenario data between test methods.
 */
class IntegrationMySql(
    private val label: String,
    private val environment: (String) -> String? = System::getenv
) {
    private class Configuration(val url: String, val username: String, val password: String)
    private val scripts = listOf("10_identity.sql", "20_organization.sql", "30_events.sql",
        "40_reservations.sql", "50_notifications.sql", "70_application_admission.sql", "80_feature_flags.sql",
        "90_developer_operations.sql").map { "db/schema/$it" }

    companion object {
        // Lazy startup keeps in-memory slices and native MySQL runs from starting Docker.
        private val workerMySql by lazy {
            MySQLContainer("mysql:8.4.10")
                .withUsername("root")
                .withPassword(UUID.randomUUID().toString())
                .apply { start() }
        }
    }

    private val configuration by lazy {
        require(label.matches(Regex("[a-z0-9_]+"))) { "Invalid test database label" }
        // Keep the full UUID within MySQL's 64-character limit. Alphanumeric names are literal in GRANT.
        val name = "bbtest${label.replace("_", "").take(26)}${UUID.randomUUID().toString().replace("-", "")}"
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

    private fun initializeDatabase(base: String, name: String, rootPassword: String, directory: Path? = null): Configuration {
        val options = "?serverTimezone=Asia/Seoul&characterEncoding=UTF-8&allowPublicKeyRetrieval=true&useSSL=false"
        DriverManager.getConnection(base + options, "root", rootPassword).use { connection ->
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
        val username = "bb" + name.takeLast(30)
        val password = UUID.randomUUID().toString()
        DriverManager.getConnection(url, "root", rootPassword).use { connection ->
            scripts.forEach { ScriptUtils.executeSqlScript(connection, ClassPathResource(it)) }
            connection.createStatement().use { statement ->
                statement.executeUpdate("CREATE USER '$username'@'%' IDENTIFIED BY '$password'")
                statement.executeUpdate("GRANT ALL PRIVILEGES ON `$name`.* TO '$username'@'%'")
            }
        }
        return Configuration(url, username, password)
    }

    fun register(registry: DynamicPropertyRegistry) {
        val config = configuration
        registry.add("spring.datasource.url") { config.url }
        registry.add("spring.datasource.username") { config.username }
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
