package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import org.springframework.util.StringUtils

@Component
@Profile("prod")
class ProdSecretsValidator(private val authProperties: FoundationAuthProperties) : ApplicationRunner {

    override fun run(args: ApplicationArguments) {
        requireSecret("JWT_SECRET", authProperties.jwt.secret)
        requireSecret("PHONE_VERIFICATION_CODE_PEPPER", authProperties.phoneVerification.codePepper)
        requireSecret(
            "SCHOOL_EMAIL_VERIFICATION_PROOF_PEPPER",
            authProperties.schoolEmailVerification.proofPepper
        )
        // Apple is optional. Once it is enabled, deleting an account must be able to revoke Apple tokens.
        if (authProperties.apple.isEnabled) {
            requireValue("APPLE_TEAM_ID", authProperties.apple.teamId)
            requireValue("APPLE_KEY_ID", authProperties.apple.keyId)
            requireSecret("APPLE_PRIVATE_KEY", authProperties.apple.privateKey)
        }
        for (provider in SocialLoginProvider.entries.filter { it != SocialLoginProvider.APPLE }) {
            val oauth = authProperties.requireProvider(provider)
            requireSecret(provider.name + "_CLIENT_ID", oauth.clientId)
            if (provider == SocialLoginProvider.NAVER) {
                requireSecret(provider.name + "_CLIENT_SECRET", oauth.clientSecret)
            }
            requireValue(provider.name + "_REDIRECT_URI", oauth.redirectUri)
            requireValue(provider.name + "_TOKEN_URI", oauth.tokenUri)
            requireValue(provider.name + "_USER_INFO_URI", oauth.userInfoUri)
        }
    }

    private fun requireSecret(name: String, value: String?) {
        requireValue(name, value)
        val normalized = value!!.lowercase()
        if (normalized.contains("change-this") ||
            normalized.contains("placeholder") ||
            normalized.contains("your-") ||
            normalized.contains("development-only")
        ) {
            throw IllegalStateException("$name must not use a placeholder value in prod")
        }
    }

    private fun requireValue(name: String, value: String?) {
        if (!StringUtils.hasText(value)) {
            throw IllegalStateException("$name must be configured in prod")
        }
    }
}
