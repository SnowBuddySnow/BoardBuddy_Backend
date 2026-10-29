package com.boardbuddy.boardbuddyserver.event.application

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.springframework.boot.test.context.runner.ApplicationContextRunner

class EventConsentExpirationSchedulerTest {
    private val service = mock<EventConsentService>()
    private val context = ApplicationContextRunner()
        .withBean(EventConsentService::class.java, { service })
        .withUserConfiguration(EventConsentExpirationScheduler::class.java)

    @Test
    fun canonicalBackendKeepsTheExpirationWorkerByDefault() {
        context.run { application ->
            assertThat(application).hasSingleBean(EventConsentExpirationScheduler::class.java)
            application.getBean(EventConsentExpirationScheduler::class.java).cancelExpiredConsentApplications()
            verify(service).cancelExpiredConsentApplications()
        }
    }

    @Test
    fun temporaryHttpBridgeDoesNotRunTheExpirationWorker() {
        context.withPropertyValues("boardbuddy.background-jobs.enabled=false").run { application ->
            assertThat(application).doesNotHaveBean(EventConsentExpirationScheduler::class.java)
            assertThat(application).hasSingleBean(EventConsentService::class.java)
        }
    }
}
