package com.boardbuddy.boardbuddyserver.account.infrastructure

interface PhoneVerificationSender {
    /**
     * Delivery adapter boundary. A SOLAPI implementation only needs to provide this method as a Spring bean.
     * Throwing an exception rolls back challenge creation so unsent codes cannot be confirmed.
     */
    fun sendVerificationCode(normalizedPhoneNumber: String, code: String)
}
