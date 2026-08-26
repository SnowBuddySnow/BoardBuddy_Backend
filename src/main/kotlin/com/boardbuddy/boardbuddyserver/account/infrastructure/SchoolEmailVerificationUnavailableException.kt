package com.boardbuddy.boardbuddyserver.account.infrastructure

class SchoolEmailVerificationUnavailableException : RuntimeException {
    constructor(message: String) : super(message)
    constructor(message: String, cause: Throwable) : super(message, cause)
}
