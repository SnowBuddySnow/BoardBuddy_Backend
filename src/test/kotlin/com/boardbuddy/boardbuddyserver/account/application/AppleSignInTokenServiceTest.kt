package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AppleSignInStore
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.web.reactive.function.client.WebClient
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import java.time.Clock
import java.util.Base64

class AppleSignInTokenServiceTest {

    private fun service(teamId: String? = "TEAM123456", keyId: String? = "KEY1234567", privateKey: String?) = AppleSignInTokenService(
        FoundationAuthProperties(apple = FoundationAuthProperties.Apple(teamId = teamId, keyId = keyId, privateKey = privateKey)),
        mock<AppleSignInStore>(),
        WebClient.builder(),
        Clock.systemUTC(),
        mock<PlatformTransactionManager>()
    )

    @Test
    fun aMalformedKeyStopsStartupWithoutEchoingIt() {
        assertThatThrownBy { service(privateKey = "-----BEGIN PRIVATE KEY-----\nnot-a-key\n-----END PRIVATE KEY-----") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("APPLE_PRIVATE_KEY")
            .hasMessageNotContaining("not-a-key")
    }

    @Test
    fun aValidKeyLoadsAndAMissingOneLeavesExchangeOff() {
        val key = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().private
        service(privateKey = Base64.getEncoder().encodeToString(key.encoded))

        // Without the key, sign-in proceeds without an exchange (development only; production requires the key).
        assertThat(service(teamId = null, keyId = null, privateKey = null).exchange("kr.boardbuddy.app", null)).isNull()
        assertThatThrownBy { service(teamId = null, keyId = null, privateKey = null).exchange("kr.boardbuddy.app", "c", "http://evil.example/") }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun retriesBackOffFromFifteenMinutesToADay() {
        assertThat(AppleSignInTokenService.retryDelay(0)).isEqualTo(java.time.Duration.ofMinutes(15))
        assertThat(AppleSignInTokenService.retryDelay(2)).isEqualTo(java.time.Duration.ofMinutes(60))
        assertThat(AppleSignInTokenService.retryDelay(30)).isEqualTo(java.time.Duration.ofDays(1))
    }
}
