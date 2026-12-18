package com.boardbuddy.boardbuddyserver.account.infrastructure

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.reactive.function.client.WebClient

@Configuration
class AppleSignInConfiguration {
    /** One verifier per application so Apple's signing keys are cached across sign-ins. */
    @Bean
    fun appleIdentityTokenVerifier(webClientBuilder: WebClient.Builder, authProperties: FoundationAuthProperties) =
        AppleIdentityTokenVerifier(webClientBuilder, authProperties.apple)
}
