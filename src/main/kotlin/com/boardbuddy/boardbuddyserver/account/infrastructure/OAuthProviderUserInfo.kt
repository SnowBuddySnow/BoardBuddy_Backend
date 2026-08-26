package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider

data class OAuthProviderUserInfo(
    val provider: SocialLoginProvider,
    val providerUserId: String,
    val email: String?,
    val profileImageUrl: String?
)
