package com.boardbuddy.boardbuddyserver.support

import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal fun <T> concurrentRequests(requests: List<() -> T>): List<T> {
    val ready = CyclicBarrier(requests.size)
    val executor = Executors.newFixedThreadPool(requests.size)
    try {
        val results = requests.map { request ->
            executor.submit<T> {
                ready.await(5, TimeUnit.SECONDS)
                request()
            }
        }
        return results.map { it.get(15, TimeUnit.SECONDS) }
    } finally {
        executor.shutdownNow()
    }
}
