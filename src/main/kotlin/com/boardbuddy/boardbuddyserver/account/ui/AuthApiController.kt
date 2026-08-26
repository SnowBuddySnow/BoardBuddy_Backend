package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.OAuthAccountService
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
    private val accountRepository: AccountRepository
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

        return ResponseEntity.status(HttpStatus.CREATED).body(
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
        val refreshToken = extractBearerToken(authorization)
        if (!jwtService.isRefreshToken(refreshToken)) {
            throw IllegalArgumentException("Refresh token is required")
        }
        val accountId = jwtService.getAccountId(refreshToken)
        val account = accountRepository.findById(accountId)
            .orElseThrow { IllegalArgumentException("Authenticated account not found") }
        if (account.status == AccountStatus.DELETED || account.status == AccountStatus.SUSPENDED) {
            throw IllegalArgumentException("Authenticated account not found")
        }
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Tokens refreshed",
                TokenPairResponse(
                    jwtService.generateAccessToken(accountId),
                    jwtService.generateRefreshToken(accountId)
                )
            )
        )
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
        val refreshToken: String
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
                    result.refreshToken
                )
            }
        }
    }

    data class TokenPairResponse(val accessToken: String, val refreshToken: String)
}
