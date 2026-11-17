package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider

data class OAuthProviderUserInfo(
    val provider: SocialLoginProvider,
    val providerUserId: String,
    val email: String?,
    val profileImageUrl: String?,
    val signupPrefill: SignupPrefill? = null
)

/** Provider hints only: never evidence of local identity verification. */
data class SignupPrefill(
    val name: String?,
    val phoneNumber: String?,
    val gender: com.boardbuddy.boardbuddyserver.account.domain.ProfileGender? = null,
    val missingConsentScopes: List<String> = emptyList()
)
