package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider

data class PhoneVerificationResult(
    val resolution: PhoneVerificationResolution,
    val accountId: Long?,
    val status: AccountStatus,
    val userType: AccountType,
    val accessToken: String,
    val refreshToken: String,
    val linkedProviders: List<SocialLoginProvider> = emptyList()
)
