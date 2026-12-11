package com.boardbuddy.boardbuddyserver.featureflag

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.ConcurrentHashMap

@Service
class FeatureFlags(val registry: FlagRegistry, val cache: FlagSnapshotCache) {
    private val logger = LoggerFactory.getLogger(javaClass)
    private val lastSkipLog = ConcurrentHashMap<String, Long>()

    fun isEnabled(key: String): Boolean = registry.resolve(key, cache.get().rows).enabled
    fun requireEnabled(key: String) {
        if (!isEnabled(key)) throw FlagException(404, "FEATURE_NOT_AVAILABLE")
    }

    fun shouldRun(key: String): Boolean {
        check(registry.requireActive(key).kind == FlagKind.OPS) { "Expected an OPS flag" }
        val enabled = try { isEnabled(key) } catch (_: FlagException) { false }
        if (!enabled) {
            val now = System.nanoTime()
            lastSkipLog.compute(key) { _, previous ->
                if (previous == null || now - previous >= java.time.Duration.ofMinutes(1).toNanos()) {
                    logger.info("Skipping operation while feature flag {} is disabled or unavailable", key)
                    now
                } else previous
            }
        }
        return enabled
    }
}
