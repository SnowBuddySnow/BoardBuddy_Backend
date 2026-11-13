package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.OAuthAccountService
import com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthLoginResult
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.Locale

@RestController
@RequestMapping("/api/auth")
class AuthApiController(
    private val oauthAccountService: OAuthAccountService,
    private val jwtService: FoundationJwtService,
    private val accountRepository: AccountRepository,
    private val refreshTokenService: RefreshTokenService
) {

    @PostMapping("/social/{provider}")
    fun loginWithProvider(
        @PathVariable provider: String,
        @RequestHeader("Authorization") authorization: String
    ): ResponseEntity<ApiResponse<OAuthLoginResponse>> {
        val result = oauthAccountService.login(parseProvider(provider), extractBearerToken(authorization))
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
