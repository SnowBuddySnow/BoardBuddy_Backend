package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider

interface OAuthProviderClient {
    fun fetchUserInfo(provider: SocialLoginProvider, accessToken: String): OAuthProviderUserInfo

    fun exchangeAuthorizationCode(
        provider: SocialLoginProvider,
        code: String,
        state: String? = null,
        redirectUri: String? = null
    ): String {
        throw IllegalArgumentException("Authorization code exchange is not supported for provider: $provider")
    }
}
