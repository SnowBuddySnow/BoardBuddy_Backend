package com.boardbuddy.boardbuddyserver.common.exception

/**
 * 중복 예약 예외
 * 동일한 날짜에 이미 예약이 존재할 때 발생
 */
class DuplicateReservationException : RuntimeException {
    constructor(message: String) : super(message)
    constructor(message: String, cause: Throwable) : super(message, cause)
}
