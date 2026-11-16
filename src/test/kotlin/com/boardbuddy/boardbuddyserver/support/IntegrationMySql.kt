package com.boardbuddy.boardbuddyserver.support

import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.datasource.init.ScriptUtils
import org.springframework.test.context.DynamicPropertyRegistry
import org.testcontainers.containers.MySQLContainer
import java.nio.file.Path
import java.sql.DriverManager
import java.util.UUID

/** Real MySQL in both modes. Native mode accepts only the disposable runner's guarded localhost DB. */
class IntegrationMySql(
    private val label: String,
    private val environment: (String) -> String? = System::getenv
) : AutoCloseable {
    private var container: MySQLContainer<*>? = null
    private class Configuration(val url: String, val username: String, val password: String)
    private val scripts = listOf("10_identity.sql", "20_organization.sql", "30_events.sql",
        "40_reservations.sql", "50_notifications.sql", "60_stay_announcements.sql").map { "db/schema/$it" }

    private val configuration by lazy {
        val portText = environment("BOARD_BUDDY_TEST_MYSQL_PORT")
        val directoryText = environment("BOARD_BUDDY_TEST_MYSQL_DIRECTORY")
        val password = environment("BOARD_BUDDY_TEST_MYSQL_PASSWORD")
        if (listOf(portText, directoryText, password).all { it == null }) {
            val mysql = MySQLContainer("mysql:8.4").withInitScripts(*scripts.toTypedArray())
            container = mysql
            mysql.start()
            Configuration("${mysql.jdbcUrl}?serverTimezone=Asia/Seoul&characterEncoding=UTF-8",
                mysql.username, mysql.password)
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
            val base = "jdbc:mysql://127.0.0.1:$port/"
            val options = "?serverTimezone=Asia/Seoul&characterEncoding=UTF-8&allowPublicKeyRetrieval=true&useSSL=false"
            val name = "bb_test_${label}_${UUID.randomUUID().toString().replace("-", "")}".also {
                require(it.matches(Regex("[a-z0-9_]+"))) { "Invalid test database label" }
            }
            DriverManager.getConnection(base + options, "root", password).use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT @@datadir, VERSION()").use { result ->
                        check(result.next())
                        check(Path.of(result.getString(1)).toRealPath() == directory) {
                            "Refusing to initialize a database outside the disposable server"
                        }
                        check(result.getString(2).startsWith("8.4.")) { "Native integration tests require MySQL 8.4" }
                    }
                    // No caller-supplied JDBC URL, arbitrary database name, existing service or live data.
                    statement.executeUpdate("CREATE DATABASE `$name` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci")
                }
            }
            val url = base + name + options
            DriverManager.getConnection(url, "root", password).use { connection ->
                scripts.forEach { ScriptUtils.executeSqlScript(connection, ClassPathResource(it)) }
            }
            Configuration(url, "root", password)
        }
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

    override fun close() {
        container?.stop()
    }
}
