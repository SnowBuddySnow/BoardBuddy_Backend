package com.boardbuddy.boardbuddyserver.notification.application

import jakarta.annotation.PostConstruct
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDateTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

sealed interface PushResult {
    class Accepted(val ticket: String) : PushResult
    data object Delivered : PushResult
    data object Unregistered : PushResult
    data object Retry : PushResult
    data object Rejected : PushResult
}

interface PushTransport {
    fun send(token: String): PushResult
    fun receipt(ticket: String): PushResult
}

@Component
class PushDelivery(
    private val outbox: PushOutbox,
    private val transport: PushTransport,
    private val settings: PushSettings,
    private val clock: Clock
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun drain() {
        if (!settings.active) return
        outbox.expandNext(now())
        repeat(25) {
            val claim = outbox.claim(now()) ?: return
            val result = when {
                claim.attempt > MAX_ATTEMPTS -> PushResult.Rejected
                claim.ticket != null -> transport.receipt(claim.ticket)
                else -> outbox.tokenFor(claim, now())?.let(transport::send) ?: PushResult.Rejected
            }
            outbox.complete(claim, result, now())
            if (result == PushResult.Retry) {
                // Back off across the queue on provider or network failures.
                log.warn("Expo push request deferred or retry limit reached")
                return
            }
        }
    }

    private fun now() = LocalDateTime.now(clock)
}

/** Keep network latency off Spring's shared scheduler and off the notification request thread. */
@Component
@ConditionalOnProperty(prefix = "boardbuddy.background-jobs", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class PushScheduler(private val delivery: PushDelivery, private val settings: PushSettings) {
    private val worker = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("expo-push").factory())

    @PostConstruct
    fun start() {
        if (!settings.active) return
        worker.scheduleWithFixedDelay({
            try {
                delivery.drain()
            } catch (_: Exception) {
                // No payload, registration, ticket, credential or provider exception text in the logs.
                LoggerFactory.getLogger(javaClass).warn("Expo push processing interrupted")
            }
        }, 5, 5, TimeUnit.SECONDS)
    }

    @PreDestroy
    fun stop() {
        worker.shutdownNow()
    }
}
