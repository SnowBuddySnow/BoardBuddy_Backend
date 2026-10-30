package com.boardbuddy.boardbuddyserver.event.application

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty(prefix = "boardbuddy.background-jobs", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class EventConsentExpirationScheduler(private val consentService: EventConsentService) {
    @Scheduled(fixedDelayString = "\${boardbuddy.event-consent.expiration-scan-ms:60000}")
    fun cancelExpiredConsentApplications() = consentService.cancelExpiredConsentApplications()
}
