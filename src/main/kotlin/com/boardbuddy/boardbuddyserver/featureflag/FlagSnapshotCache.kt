package com.boardbuddy.boardbuddyserver.featureflag

import org.slf4j.LoggerFactory
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class FlagSnapshot(val rows: Map<String, Boolean>, val loadedAt: Instant)

class FlagSnapshotCache(
    private val load: () -> Map<String, Boolean>,
    private val ttl: Duration = Duration.ofSeconds(5),
    private val wait: Duration = Duration.ofMillis(500),
    private val coldRetry: Duration = Duration.ofSeconds(1),
    private val nanoTime: () -> Long = System::nanoTime,
    private val now: () -> Instant = Instant::now,
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "feature-flag-snapshot").apply { isDaemon = true }
    }
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(javaClass)
    private var snapshot: FlagSnapshot? = null
    private var flight: CompletableFuture<Void>? = null
    private var refreshAt: Long? = null
    private var generation = 0L

    init { require(!ttl.isNegative && !ttl.isZero && !wait.isNegative && !coldRetry.isNegative) }

    fun get(): FlagSnapshot {
        var started = false
        val pending = synchronized(this) {
            val time = nanoTime()
            if (refreshAt?.let { time - it < 0 } == true) {
                snapshot?.let { return it }
                throw unavailable()
            }
            if (flight == null) {
                val startGeneration = generation
                val completion = CompletableFuture<Void>()
                flight = completion
                started = true
                executor.execute {
                    try {
                        val rows = load().toMap()
                        synchronized(this) {
                            if (generation == startGeneration) {
                                snapshot = FlagSnapshot(rows, now())
                                refreshAt = nanoTime() + ttl.toNanos()
                            }
                        }
                    } catch (failure: Exception) {
                        synchronized(this) {
                            if (generation == startGeneration) {
                                refreshAt = nanoTime() + (if (snapshot == null) coldRetry else ttl).toNanos()
                            }
                        }
                        logger.warn("Feature flag snapshot refresh failed; retaining the last successful snapshot ({})", failure.javaClass.simpleName)
                    } finally {
                        synchronized(this) { flight = null }
                        completion.complete(null)
                    }
                }
            }
            if (!started) snapshot?.let { return it }
            flight!!
        }
        try {
            pending.get(wait.toMillis(), TimeUnit.MILLISECONDS)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (_: java.util.concurrent.TimeoutException) {
            // The single loader continues; no other caller starts a second DB request.
        }
        return synchronized(this) { snapshot ?: throw unavailable() }
    }

    fun expire() = synchronized(this) { generation++; refreshAt = null }
    fun lastSuccessful(): FlagSnapshot? = synchronized(this) { snapshot }
    override fun close() { executor.shutdownNow() }
    private fun unavailable() = FlagException(503, "FEATURE_FLAGS_UNAVAILABLE")
}
