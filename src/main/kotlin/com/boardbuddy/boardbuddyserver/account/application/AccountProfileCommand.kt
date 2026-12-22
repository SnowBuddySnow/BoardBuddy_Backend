package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.AccountConsentKind
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender

data class AccountProfileCommand(
    val userType: AccountType?,
    val displayName: String,
    val email: String?,
    val schoolId: Long?,
    val studentNumber: String?,
    val gender: ProfileGender?,
    val phoneNumber: String,
    val schoolEmailChallengeId: String? = null,
    val nonMemberConversionToken: String? = null,
    val consents: List<SignupConsent> = emptyList()
)

/** A required consent the member ticked on the sign-up form, with the version of the document shown. */
data class SignupConsent(val kind: AccountConsentKind, val documentVersion: String?)
