package com.boardbuddy.boardbuddyserver.featureflag

import org.springframework.boot.health.contributor.Health
import org.springframework.boot.health.contributor.HealthIndicator
import org.springframework.boot.context.event.ApplicationStartedEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import io.micrometer.core.instrument.MeterRegistry

@Component("featureFlagsHealthIndicator")
class FlagHealthIndicator(private val cache: FlagSnapshotCache, private val registry: FlagRegistry, meters: MeterRegistry) : HealthIndicator {
    init {
        meters.gauge("boardbuddy.feature.flags.snapshot.age.seconds", cache) {
            it.lastSuccessful()?.let { snapshot ->
                java.time.Duration.between(snapshot.loadedAt, java.time.Instant.now()).seconds.coerceAtLeast(0).toDouble()
            } ?: -1.0
        }
    }
    @EventListener(ApplicationStartedEvent::class)
    fun preload() { try { cache.get() } catch (_: FlagException) { /* Readiness stays DOWN; probes retry. */ } }

    override fun health(): Health = try {
        // Health probes also retry a failed cold start without requiring user traffic.
        cache.get()
        val snapshot = cache.lastSuccessful()!!
        Health.up().withDetail("loadedAt", snapshot.loadedAt)
            .withDetail("snapshotAgeSeconds", java.time.Duration.between(snapshot.loadedAt, java.time.Instant.now()).seconds)
            .withDetail("registered", registry.active.size).build()
    } catch (_: FlagException) {
        Health.down().build()
    }
}
