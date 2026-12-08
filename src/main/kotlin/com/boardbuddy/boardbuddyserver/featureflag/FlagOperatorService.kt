package com.boardbuddy.boardbuddyserver.featureflag

import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import org.springframework.stereotype.Service

@Service
class FlagOperatorService(
    private val access: SchoolManagementDeveloperAccess,
    private val flags: FeatureFlags,
    private val store: FlagStore
) {
    fun list(actor: Long): Map<String, Any> {
        authorize(actor)
        return database {
            val rows = store.load()
            val registry = flags.registry
            mapOf("flags" to (registry.active.keys + registry.retired.keys).sorted().map { key ->
                val value = registry.resolve(key, rows)
                mapOf(
                    "key" to key, "enabled" to value.enabled, "source" to value.source,
                    "metadata" to (registry.active[key] ?: registry.retired[key]),
                    "lastChange" to store.audit(key, 1).firstOrNull()
                )
            })
        }
    }

    fun audit(actor: Long, key: String, limit: Int): List<FlagAudit> {
        authorize(actor)
        if (key !in flags.registry.active && key !in flags.registry.retired) throw FlagException(404, "FEATURE_FLAG_NOT_FOUND")
        require(limit in 1..200) { "limit must be between 1 and 200" }
        return database { store.audit(key, limit) }
    }

    fun change(actor: Long, key: String, enabled: Boolean, expected: Boolean, reason: String): FlagChange {
        authorize(actor)
        flags.registry.requireActive(key)
        val cleaned = reason.trim()
        require(cleaned.codePointCount(0, cleaned.length) in 1..500) { "reason must contain 1 to 500 characters" }
        val result = database { store.change(key, flags.registry.defaultValue(key), enabled, expected, actor, cleaned) }
        if (result.changed) flags.cache.expire()
        return result
    }

    private fun authorize(actor: Long) {
        if (!access.isDeveloper(actor)) throw FlagException(403, "OPERATOR_ACCESS_REQUIRED")
    }

    private fun <T> database(block: () -> T): T = try { block() } catch (failure: FlagException) {
        throw failure
    } catch (_: java.sql.SQLException) {
        throw FlagException(503, "FEATURE_FLAGS_UNAVAILABLE")
    } catch (_: org.springframework.dao.DataAccessException) {
        throw FlagException(503, "FEATURE_FLAGS_UNAVAILABLE")
    }
}
