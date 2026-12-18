package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import org.springframework.boot.context.properties.ConfigurationProperties
import java.util.EnumMap

@ConfigurationProperties(prefix = "boardbuddy.auth")
class FoundationAuthProperties(
    var jwt: Jwt = Jwt(),
    var phoneVerification: PhoneVerification = PhoneVerification(),
    var schoolEmailVerification: SchoolEmailVerification = SchoolEmailVerification(),
    var oauth: MutableMap<SocialLoginProvider, OAuthProvider> = EnumMap(SocialLoginProvider::class.java),
    var apple: Apple = Apple()
) {

    fun requireProvider(provider: SocialLoginProvider): OAuthProvider {
        return oauth[provider]
            ?: throw IllegalStateException("OAuth provider is not configured: $provider")
    }

    class Jwt(
        var secret: String? = null,
        var accessTokenExpiration: Long = 3_600_000L,
        var refreshTokenExpiration: Long = 604_800_000L,
        var nativeRefreshTokenExpiration: Long = 2_592_000_000L
    )

    class OAuthProvider(
        var clientId: String? = null,
        var clientSecret: String? = null,
        var redirectUri: String? = null,
        var tokenUri: String? = null,
        var userInfoUri: String? = null
    )

    /**
     * Sign in with Apple. Disabled while [audiences] is empty; the `apple-sign-in` flag also has to be on.
     *
     * [teamId], [keyId] and [privateKey] (a Sign in with Apple key, PKCS#8 PEM) sign the client secret
     * used to exchange authorization codes and to revoke tokens when an account is deleted, as App
     * Store guideline 5.1.1(v) requires. Production refuses to start with audiences but without them.
     */
    class Apple(
        /** Accepted `aud` values: the iOS bundle ID and, for web, the Services ID. */
        var audiences: List<String> = emptyList(),
        var issuer: String = "https://appleid.apple.com",
        var jwksUri: String = "https://appleid.apple.com/auth/keys",
        var tokenUri: String = "https://appleid.apple.com/auth/token",
        var revokeUri: String = "https://appleid.apple.com/auth/revoke",
        var teamId: String? = null,
        var keyId: String? = null,
        var privateKey: String? = null
    ) {
        val isEnabled: Boolean get() = audiences.any { it.isNotBlank() }
        val canRevoke: Boolean get() = !teamId.isNullOrBlank() && !keyId.isNullOrBlank() && !privateKey.isNullOrBlank()
    }

    class PhoneVerification(
        var isRequired: Boolean = true,
        var codePepper: String = "boardbuddy-development-only-phone-verification-pepper",
        var codeTtlSeconds: Long = 300,
        var maxAttempts: Int = 5,
        var minRequestIntervalSeconds: Int = 60,
        var maxRequestsPerDay: Int = 5,
        var solapi: Solapi = Solapi()
    )

    class Solapi(
        var isEnabled: Boolean = false,
        var apiKey: String? = null,
        var apiSecret: String? = null,
        var senderNumber: String? = null,
        var apiBaseUrl: String = "https://api.solapi.com",
        var connectTimeoutSeconds: Int = 3,
        var readTimeoutSeconds: Int = 8
    )

    class SchoolEmailVerification(
        var proofPepper: String = "boardbuddy-development-only-school-email-proof-pepper",
        var proofTtlSeconds: Long = 900,
        var maxAttempts: Int = 5,
        var minRequestIntervalSeconds: Int = 60,
        var maxRequestsPerDay: Int = 5,
        var frontendBaseUrl: String = "http://localhost:5173",
        var smtp: Smtp = Smtp()
    )

    class Smtp(
        var isEnabled: Boolean = false,
        var fromAddress: String = "no-reply@boardbuddy.app"
    )
}
