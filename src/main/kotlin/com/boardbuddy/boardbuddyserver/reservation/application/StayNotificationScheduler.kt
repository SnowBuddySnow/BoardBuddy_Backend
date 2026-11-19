package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayNotificationJobRepository
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.data.domain.PageRequest
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.LocalDateTime

@Component
@ConditionalOnProperty(prefix = "boardbuddy.background-jobs", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class StayNotificationScheduler(private val jobs: StayNotificationJobRepository, private val service: StayNotificationService, private val clock: Clock, private val days: com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository, private val bookings: ReservationBookingService) {
    private val logger = LoggerFactory.getLogger(javaClass)
    private var promotionCursor = 0L
    @Scheduled(fixedDelayString = "\${boardbuddy.stay-notification.scan-ms:15000}")
    fun deliver() {
        // Recheck when quota is restored or capacity changes, even without a new cancellation.
        val candidates = days.promotionCandidateIds(java.time.LocalDate.now(clock), promotionCursor, PageRequest.of(0, 50))
        promotionCursor = candidates.lastOrNull() ?: 0L
        candidates.forEach { id ->
            try { bookings.reconcileWaitingDay(id) } catch (failure: Exception) { logger.warn("Waitlist reconciliation {} will be retried", id, failure) }
        }
        jobs.dueIds(LocalDateTime.now(clock), PageRequest.of(0, 50)).forEach { id ->
            try { service.deliver(id) } catch (failure: Exception) {
                logger.warn("Stay notification job {} will be retried", id, failure)
                try { service.retryLater(id) } catch (retryFailure: Exception) { logger.warn("Could not defer stay notification job {}", id, retryFailure) }
            }
        }
    }
}
