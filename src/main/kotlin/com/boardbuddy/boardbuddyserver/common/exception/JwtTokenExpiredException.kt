package com.boardbuddy.boardbuddyserver.common.exception

/**
 * JWT 토큰 만료 예외
 */
class JwtTokenExpiredException : RuntimeException {
    constructor(message: String) : super(message)
    constructor(message: String, cause: Throwable) : super(message, cause)
}
