package com.boardbuddy.boardbuddyserver.featureflag

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class FlagSnapshotCacheTest {
    @Test fun `warm failures retain a disabled kill switch and retry only after TTL`() {
        val time = AtomicLong()
        val calls = AtomicInteger()
        FlagSnapshotCache(load = {
            if (calls.incrementAndGet() > 1) error("DB unavailable")
            mapOf("worker" to false)
        }, nanoTime = time::get).use { cache ->
            assertThat(cache.get().rows["worker"]).isFalse()
            time.set(Duration.ofSeconds(6).toNanos())
            assertThat(cache.get().rows["worker"]).isFalse()
            repeat(100) { assertThat(cache.get().rows["worker"]).isFalse() }
            assertThat(calls.get()).isEqualTo(2)
            time.set(Duration.ofSeconds(12).toNanos())
            cache.get()
            assertThat(calls.get()).isEqualTo(3)
        }
    }

    @Test fun `cold failures do not use defaults and back off before retry`() {
        val time = AtomicLong()
        val calls = AtomicInteger()
        FlagSnapshotCache(load = { calls.incrementAndGet(); error("offline") }, nanoTime = time::get).use { cache ->
            repeat(20) { assertThat(assertThrows<FlagException> { cache.get() }.status).isEqualTo(503) }
            assertThat(calls.get()).isEqualTo(1)
            time.set(Duration.ofSeconds(2).toNanos())
            assertThrows<FlagException> { cache.get() }
            assertThat(calls.get()).isEqualTo(2)
        }
    }

    @Test fun `cold wait is bounded and callers share a single loader`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val callers = Executors.newFixedThreadPool(12)
        FlagSnapshotCache(load = {
            calls.incrementAndGet(); entered.countDown(); release.await(5, TimeUnit.SECONDS)
            mapOf("worker" to false)
        }, wait = Duration.ofMillis(20)).use { cache ->
            try {
                val requests = (1..12).map { callers.submit<Int> { assertThrows<FlagException> { cache.get() }.status } }
                assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue()
                requests.forEach { assertThat(it.get(2, TimeUnit.SECONDS)).isEqualTo(503) }
                assertThat(calls.get()).isEqualTo(1)
            } finally { release.countDown(); callers.shutdownNow() }
        }
    }

    @Test fun `invalidation discards a pre-commit read and keeps other requests non-blocking`() {
        val time = AtomicLong()
        val calls = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val caller = Executors.newSingleThreadExecutor()
        FlagSnapshotCache(load = {
            when (calls.incrementAndGet()) {
                1 -> mapOf("worker" to true)
                2 -> { entered.countDown(); release.await(5, TimeUnit.SECONDS); mapOf("worker" to true) }
                else -> mapOf("worker" to false)
            }
        }, nanoTime = time::get).use { cache ->
            try {
                cache.get()
                time.set(Duration.ofSeconds(6).toNanos())
                val request = caller.submit<FlagSnapshot> { cache.get() }
                assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue()
                // The second caller uses the old snapshot without waiting for the loader.
                assertThat(cache.get().rows["worker"]).isTrue()
                cache.expire()
                release.countDown()
                request.get(2, TimeUnit.SECONDS)
                assertThat(cache.get().rows["worker"]).isFalse()
                assertThat(calls.get()).isEqualTo(3)
            } finally { release.countDown(); caller.shutdownNow() }
        }
    }
}
