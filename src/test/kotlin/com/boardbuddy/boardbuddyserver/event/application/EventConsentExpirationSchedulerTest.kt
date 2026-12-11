package com.boardbuddy.boardbuddyserver.event.application

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.kotlin.verifyNoInteractions
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.OpsFlags
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.core.env.SystemEnvironmentPropertySource
import org.springframework.core.io.ClassPathResource

class EventConsentExpirationSchedulerTest {
    private val service = mock<EventConsentService>()
    private val flags = mock<FeatureFlags> {
        on { shouldRun(OpsFlags.EVENT_CONSENT_EXPIRATION) }.thenReturn(true)
    }
    private val context = ApplicationContextRunner()
        .withInitializer { application ->
            YamlPropertySourceLoader().load("application", ClassPathResource("application.yaml")).forEach {
                application.environment.propertySources.addLast(it)
            }
        }
        .withBean(EventConsentService::class.java, { service })
        .withBean(FeatureFlags::class.java, { flags })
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
    fun disabledOpsFlagLeavesExpirationWorkUntouched() {
        whenever(flags.shouldRun(OpsFlags.EVENT_CONSENT_EXPIRATION)).thenReturn(false)
        context.run { application ->
            application.getBean(EventConsentExpirationScheduler::class.java).cancelExpiredConsentApplications()
            verifyNoInteractions(service)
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
