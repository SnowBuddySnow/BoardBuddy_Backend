package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.AppleSignInNonceService
import com.boardbuddy.boardbuddyserver.account.application.OAuthAccountService
import com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthLoginResult
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import com.boardbuddy.boardbuddyserver.featureflag.FlagException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant
import java.util.Locale

@RestController
@RequestMapping("/api/auth")
class AuthApiController(
    private val oauthAccountService: OAuthAccountService,
    private val jwtService: FoundationJwtService,
    private val accountRepository: AccountRepository,
    private val refreshTokenService: RefreshTokenService,
    private val authProperties: FoundationAuthProperties,
    private val appleNonces: AppleSignInNonceService,
    private val flags: FeatureFlags
) {

    @GetMapping("/social/{provider}/config")
    fun getProviderConfig(
        @PathVariable provider: String,
        /** Apple only: the client asking (the web Services ID); enabled only if the server accepts its tokens. */
        @RequestParam(required = false) clientId: String? = null
    ): ResponseEntity<ApiResponse<OAuthProviderConfigResponse>> {
        val parsedProvider = parseProvider(provider)
        if (parsedProvider == SocialLoginProvider.APPLE) {
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(
                ApiResponse.success(
                    200,
                    "OAuth provider config",
                    OAuthProviderConfigResponse(
                        SocialLoginProvider.APPLE,
                        authProperties.apple.isEnabled && flags.isEnabled(ReleaseFlags.APPLE_SIGN_IN) &&
                            (clientId.isNullOrBlank() || clientId.trim() in authProperties.apple.audiences.map(String::trim)),
                        null
                    )
                )
            )
        }
        val clientId = authProperties.oauth[parsedProvider]?.clientId?.trim()?.takeIf(::isConfiguredClientId)
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(
            ApiResponse.success(
                200,
                "OAuth provider config",
                OAuthProviderConfigResponse(
                    provider = parsedProvider,
                    enabled = clientId != null,
                    clientId = clientId
                )
            )
        )
    }

    @PostMapping("/social/{provider}")
    fun loginWithProvider(
        @PathVariable provider: String,
        @RequestHeader("Authorization") authorization: String
    ): ResponseEntity<ApiResponse<OAuthLoginResponse>> {
        val result = oauthAccountService.login(parseProvider(provider), extractBearerToken(authorization))
        return buildLoginResponse(result)
    }

    /** A one-time nonce for the next Apple sign-in. 404 while the `apple-sign-in` flag is off or Apple is not configured. */
    @PostMapping("/social/apple/nonce")
    fun appleNonce(): ResponseEntity<ApiResponse<AppleNonceResponse>> {
        flags.requireEnabled(ReleaseFlags.APPLE_SIGN_IN)
        if (!authProperties.apple.isEnabled) throw FlagException(404, "FEATURE_NOT_AVAILABLE")
        val issued = appleNonces.issue()
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(
            ApiResponse.success(200, "Apple sign-in nonce issued", AppleNonceResponse(issued.nonce, issued.expiresAt))
        )
    }

    /**
     * Sign in with Apple: the identity token, the nonce it was requested with, the authorization code,
     * and, from the web, the redirect URI the code was issued for.
     */
    @PostMapping("/social/apple/token")
    fun loginWithApple(@RequestBody request: AppleLoginRequest): ResponseEntity<ApiResponse<OAuthLoginResponse>> {
        val identityToken = request.identityToken?.trim().orEmpty()
        if (identityToken.isEmpty()) throw IllegalArgumentException("Apple identity token is required")
        return buildLoginResponse(oauthAccountService.loginWithApple(identityToken, request.nonce, request.authorizationCode, request.redirectUri))
    }

    @PostMapping("/social/{provider}/code")
    fun loginWithAuthorizationCode(
        @PathVariable provider: String,
        @RequestBody request: OAuthCodeLoginRequest
    ): ResponseEntity<ApiResponse<OAuthLoginResponse>> {
        val code = request.code?.trim().orEmpty()
        if (code.isEmpty()) {
            throw IllegalArgumentException("OAuth authorization code is required")
        }
        val result = oauthAccountService.loginWithAuthorizationCode(
            parseProvider(provider),
            code,
            request.state?.trim()?.takeIf { it.isNotEmpty() },
            request.redirectUri?.trim()?.takeIf { it.isNotEmpty() }
        )
        return buildLoginResponse(result)
    }

    @PostMapping("/refresh")
    fun refresh(
        @RequestHeader("Authorization") authorization: String
    ): ResponseEntity<ApiResponse<TokenPairResponse>> {
        val pair = refreshTokenService.rotate(extractBearerToken(authorization))
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(
            ApiResponse.success(
                200,
                "Tokens refreshed",
                TokenPairResponse(
                    pair.accessToken,
                    pair.refreshToken
                )
            )
        )
    }

    @PostMapping("/logout")
    fun logout(@RequestHeader("Authorization") authorization: String): ResponseEntity<Void> {
        refreshTokenService.revoke(extractBearerToken(authorization))
        return ResponseEntity.noContent().build()
    }

    private fun buildLoginResponse(result: OAuthLoginResult): ResponseEntity<ApiResponse<OAuthLoginResponse>> {
        val accountCode = accountRepository.findById(result.accountId!!)
            .orElseThrow { IllegalArgumentException("Authenticated account not found") }
            .publicCode ?: ""

        return ResponseEntity.status(HttpStatus.CREATED).header("Cache-Control", "no-store").body(
            ApiResponse.success(
                201,
                "OAuth login resolved",
                OAuthLoginResponse.from(result, accountCode)
            )
        )
    }

    private fun isConfiguredClientId(value: String): Boolean {
        if (value.isBlank()) return false
        val normalized = value.lowercase(Locale.ROOT)
        return !normalized.startsWith("local-") &&
            !normalized.contains("change-this") &&
            !normalized.contains("placeholder") &&
            !normalized.contains("your-") &&
            !normalized.contains("development-only")
    }

    private fun parseProvider(provider: String): SocialLoginProvider {
        return try {
            SocialLoginProvider.valueOf(provider.uppercase(Locale.ROOT))
        } catch (ex: IllegalArgumentException) {
            throw IllegalArgumentException("Unsupported OAuth provider: $provider")
        }
    }

    private fun extractBearerToken(authorization: String?): String {
        if (authorization == null || !authorization.startsWith("Bearer ")) {
            throw IllegalArgumentException("Bearer provider access token is required")
        }
        return authorization.substring(7)
    }

    data class OAuthCodeLoginRequest(
        val code: String? = null,
        val state: String? = null,
        val redirectUri: String? = null
    )

    data class AppleNonceResponse(val nonce: String, val expiresAt: Instant)

    data class AppleLoginRequest(
        val identityToken: String? = null,
        val nonce: String? = null,
        val authorizationCode: String? = null,
        val redirectUri: String? = null
    )

    data class OAuthProviderConfigResponse(
        val provider: SocialLoginProvider,
        val enabled: Boolean,
        val clientId: String?
    )

    data class OAuthLoginResponse(
        val accountId: Long?,
        val accountCode: String,
        val status: AccountStatus,
        val userType: AccountType,
        val universityVerificationStatus: UniversityVerificationStatus,
        val provider: SocialLoginProvider,
        val accessToken: String,
        val refreshToken: String,
        val signupPrefill: com.boardbuddy.boardbuddyserver.account.infrastructure.SignupPrefill? = null
    ) {
        companion object {
            fun from(result: OAuthLoginResult, accountCode: String): OAuthLoginResponse {
                return OAuthLoginResponse(
                    result.accountId,
                    accountCode,
                    result.status,
                    result.userType,
                    result.universityVerificationStatus,
                    result.provider,
                    result.accessToken,
                    result.refreshToken,
                    result.signupPrefill
                )
            }
        }
    }

    data class TokenPairResponse(val accessToken: String, val refreshToken: String)
}
