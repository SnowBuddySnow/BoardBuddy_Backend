package com.boardbuddy.boardbuddyserver.event.application

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty(prefix = "boardbuddy.background-jobs", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class EventConsentExpirationScheduler(
    private val consentService: EventConsentService,
    private val featureFlags: com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
) {
    @Scheduled(fixedDelayString = "\${boardbuddy.event-consent.expiration-scan-ms:60000}")
    fun cancelExpiredConsentApplications() {
        if (!featureFlags.shouldRun(com.boardbuddy.boardbuddyserver.featureflag.OpsFlags.EVENT_CONSENT_EXPIRATION)) return
        consentService.cancelExpiredConsentApplications()
    }
}
