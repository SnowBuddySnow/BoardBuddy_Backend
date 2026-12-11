package com.boardbuddy.boardbuddyserver.featureflag

import org.springframework.stereotype.Repository
import java.security.MessageDigest
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import java.time.Instant
import javax.sql.DataSource

data class FlagAudit(
    val id: Long, val key: String, val previousEnabled: Boolean, val newEnabled: Boolean,
    val changedBy: Long, val reason: String, val recordedAt: Instant
)
data class FlagChange(val enabled: Boolean, val changed: Boolean)

@Repository
class FlagStore(private val dataSource: DataSource) {
    // Raw pool connections intentionally do not join a caller's business transaction.
    fun load(): Map<String, Boolean> = dataSource.connection.use { connection ->
        connection.prepareStatement("SELECT flag_key, enabled FROM feature_flags").use { statement ->
            statement.queryTimeout = 2
            statement.executeQuery().use { result -> buildMap {
                while (result.next()) put(result.getString(1), result.getBoolean(2))
            } }
        }
    }

    fun audit(key: String, limit: Int): List<FlagAudit> = dataSource.connection.use { connection ->
        connection.prepareStatement("SELECT * FROM feature_flag_audit_logs WHERE flag_key=? ORDER BY recorded_at DESC, id DESC LIMIT ?").use { statement ->
            statement.queryTimeout = 2
            statement.setString(1, key)
            statement.setInt(2, limit)
            statement.executeQuery().use { result -> buildList { while (result.next()) add(readAudit(result)) } }
        }
    }

    fun change(key: String, default: Boolean, enabled: Boolean, expected: Boolean, actor: Long, reason: String): FlagChange {
        // MySQL advisory locks belong to the connection, not the transaction. Keep the same
        // connection until COMMIT/ROLLBACK and RELEASE_LOCK. This also serializes absent rows.
        val lockName = "bbflag:" + MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }.take(56)
        return dataSource.connection.use { connection ->
            val acquired = try {
                connection.prepareStatement("SELECT GET_LOCK(?, 2)").use { statement ->
                    statement.queryTimeout = 3
                    statement.setString(1, lockName)
                    statement.executeQuery().use { it.next() && it.getInt(1) == 1 }
                }
            } catch (failure: Exception) {
                // If the response was lost, the server may already hold this session lock.
                connection.abort(Runnable::run)
                throw failure
            }
            if (!acquired) throw FlagException(503, "FEATURE_FLAGS_BUSY")
            try {
                connection.autoCommit = false
                val current = connection.prepareStatement("SELECT enabled FROM feature_flags WHERE flag_key=? FOR UPDATE").use { statement ->
                    statement.queryTimeout = 2
                    statement.setString(1, key)
                    statement.executeQuery().use { if (it.next()) it.getBoolean(1) else default }
                }
                if (current != expected) throw FlagException(409, "FEATURE_FLAG_CHANGED")
                if (current == enabled) {
                    connection.commit()
                    FlagChange(enabled, false)
                } else {
                    update(connection, """INSERT INTO feature_flags (flag_key, enabled) VALUES (?, ?)
                        ON DUPLICATE KEY UPDATE enabled=?, updated_at=CURRENT_TIMESTAMP(6)""") {
                        setString(1, key); setBoolean(2, enabled); setBoolean(3, enabled)
                    }
                    update(connection, """INSERT INTO feature_flag_audit_logs
                        (flag_key, previous_enabled, new_enabled, changed_by, reason) VALUES (?, ?, ?, ?, ?)""") {
                        setString(1, key); setBoolean(2, current); setBoolean(3, enabled)
                        setLong(4, actor); setString(5, reason)
                    }
                    connection.commit()
                    FlagChange(enabled, true)
                }
            } catch (failure: Exception) {
                connection.rollback()
                throw failure
            } finally {
                // A session lock must never leak back into Hikari. Evict a connection if unlock fails.
                try {
                    connection.prepareStatement("SELECT RELEASE_LOCK(?)").use { statement ->
                        statement.queryTimeout = 2
                        statement.setString(1, lockName)
                        statement.executeQuery().use {
                            if (!it.next() || it.getInt(1) != 1) throw java.sql.SQLException("Feature flag lock release failed")
                        }
                    }
                } catch (failure: Exception) {
                    connection.abort(Runnable::run)
                    throw failure
                } finally {
                    if (!connection.isClosed) connection.autoCommit = true
                }
            }
        }
    }

    private fun update(connection: Connection, sql: String, bind: PreparedStatement.() -> Unit) {
        connection.prepareStatement(sql).use { it.queryTimeout = 2; it.bind(); it.executeUpdate() }
    }

    private fun readAudit(result: ResultSet) = FlagAudit(
        result.getLong("id"), result.getString("flag_key"), result.getBoolean("previous_enabled"),
        result.getBoolean("new_enabled"), result.getLong("changed_by"), result.getString("reason"),
        result.getTimestamp("recorded_at").toInstant()
    )
}
