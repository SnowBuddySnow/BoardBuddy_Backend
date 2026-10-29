package com.boardbuddy.boardbuddyserver.event.application

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.env.SystemEnvironmentPropertySource
import org.springframework.core.io.ClassPathResource

class EventConsentExpirationSchedulerTest {
    private val service = mock<EventConsentService>()
    private val context = ApplicationContextRunner()
        .withInitializer { application ->
            YamlPropertySourceLoader().load("application", ClassPathResource("application.yaml")).forEach {
                application.environment.propertySources.addLast(it)
            }
        }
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
        context.withInitializer { application ->
            application.environment.propertySources.addFirst(
                SystemEnvironmentPropertySource(
                    "candidate-environment", mapOf("BOARD_BUDDY_BACKGROUND_JOBS_ENABLED" to "false"),
                ),
            )
        }.run { application ->
            assertThat(application).doesNotHaveBean(EventConsentExpirationScheduler::class.java)
            assertThat(application).hasSingleBean(EventConsentService::class.java)
        }
    }
}
