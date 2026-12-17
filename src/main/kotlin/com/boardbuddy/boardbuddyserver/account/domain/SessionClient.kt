package com.boardbuddy.boardbuddyserver.account.domain

/**
 * Which kind of client a refresh session belongs to. Native apps keep a longer rolling session than
 * browsers because their tokens live in the platform keychain rather than in web storage.
 */
enum class SessionClient {
    WEB,
    NATIVE;

    companion object {
        /** Sent by the BoardBuddy iOS and Android apps. Not in the CORS allow-list, so browsers cannot send it. */
        const val HEADER = "X-BoardBuddy-Client"

        fun fromHeader(value: String?): SessionClient =
            if (value?.trim().equals("native", ignoreCase = true)) NATIVE else WEB
    }
}
