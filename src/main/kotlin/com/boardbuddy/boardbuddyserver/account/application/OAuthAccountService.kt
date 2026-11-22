package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthLoginResult
import com.boardbuddy.boardbuddyserver.account.infrastructure.OAuthProviderClient
import org.springframework.stereotype.Service

@Service
class OAuthAccountService(
    private val oauthProviderClient: OAuthProviderClient,
    private val accountService: AccountService,
    private val accountDeletionService: AccountDeletionService,
    private val refreshTokenService: com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService,
    private val jwtService: FoundationJwtService
) {

    fun loginWithAuthorizationCode(
        provider: SocialLoginProvider,
        code: String,
        state: String? = null,
        redirectUri: String? = null
    ): OAuthLoginResult {
        val providerAccessToken = oauthProviderClient.exchangeAuthorizationCode(provider, code, state, redirectUri)
        return login(provider, providerAccessToken)
    }

    fun login(provider: SocialLoginProvider, providerAccessToken: String): OAuthLoginResult {
        val userInfo = oauthProviderClient.fetchUserInfo(provider, providerAccessToken)
        var account = accountService.registerOrFindSocialAccount(
            SocialAccountCommand(
                userInfo.provider,
                userInfo.providerUserId,
                userInfo.email,
                userInfo.profileImageUrl
            )
        )
        if (account.status == AccountStatus.DELETED) {
            accountDeletionService.eraseLegacyDeletedAccount(account.id!!)
            account = accountService.registerOrFindSocialAccount(
                SocialAccountCommand(
                    userInfo.provider,
                    userInfo.providerUserId,
                    userInfo.email,
                    userInfo.profileImageUrl
                )
            )
        }

        return OAuthLoginResult(
            account.id,
            account.status,
            account.userType,
            account.universityVerificationStatus,
            provider,
            jwtService.generateAccessToken(account.id),
            refreshTokenService.issue(account.id!!),
            userInfo.signupPrefill.takeIf { account.status == AccountStatus.PENDING_PROFILE }
        )
    }
}
