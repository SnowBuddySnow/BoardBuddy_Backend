package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider

data class SocialAccountCommand(
    val provider: SocialLoginProvider,
    val providerUserId: String,
    val email: String?,
    val profileImageUrl: String?
)
