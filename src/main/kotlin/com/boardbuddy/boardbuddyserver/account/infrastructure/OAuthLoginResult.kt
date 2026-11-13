package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus

data class OAuthLoginResult(
    val accountId: Long?,
    val status: AccountStatus,
    val userType: AccountType,
    val universityVerificationStatus: UniversityVerificationStatus,
    val provider: SocialLoginProvider,
    val accessToken: String,
    val refreshToken: String,
    val signupPrefill: SignupPrefill? = null
)
