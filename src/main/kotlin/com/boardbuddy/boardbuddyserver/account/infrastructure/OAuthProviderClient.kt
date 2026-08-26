package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider

interface OAuthProviderClient {
    fun fetchUserInfo(provider: SocialLoginProvider, accessToken: String): OAuthProviderUserInfo
}
