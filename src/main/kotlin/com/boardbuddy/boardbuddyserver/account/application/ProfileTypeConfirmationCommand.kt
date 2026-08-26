package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.AccountType

data class ProfileTypeConfirmationCommand(
    val userType: AccountType,
    val displayName: String?,
    val email: String?,
    val schoolId: Long?,
    val studentNumber: String?
)
