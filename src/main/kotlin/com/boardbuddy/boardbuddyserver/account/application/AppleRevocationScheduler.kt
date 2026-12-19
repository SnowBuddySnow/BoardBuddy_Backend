package com.boardbuddy.boardbuddyserver.account.application

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** Retries Apple revocations that failed when their account was erased. */
@Component
@ConditionalOnProperty(prefix = "boardbuddy.background-jobs", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class AppleRevocationScheduler(private val tokens: AppleSignInTokenService) {
    @Scheduled(
        fixedDelayString = "\${boardbuddy.auth.apple.revocation-scan-ms:300000}",
        initialDelayString = "\${boardbuddy.auth.apple.revocation-scan-ms:300000}"
    )
    fun run() = tokens.revokeDue()
}
