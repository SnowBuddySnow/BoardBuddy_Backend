package com.boardbuddy.boardbuddyserver.account.domain

enum class AccountType {
    /** Legacy value: the user must confirm Student or General once. */
    GENERAL,
    /** Confirmed general profile. */
    REGULAR,
    /** Legacy storage value for a student profile. */
    KUSBF
}
