package com.boardbuddy.boardbuddyserver.account.infrastructure

interface SchoolEmailVerificationSender {
    fun isConfigured(): Boolean = true

    fun send(email: String, schoolName: String, code: String, activationLink: String, expiresInSeconds: Long)
}
