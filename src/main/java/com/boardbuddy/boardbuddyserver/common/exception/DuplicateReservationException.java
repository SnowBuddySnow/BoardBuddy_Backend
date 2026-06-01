package com.boardbuddy.boardbuddyserver.common.exception;

/**
 * 중복 예약 예외
 * 동일한 날짜에 이미 예약이 존재할 때 발생
 */
public class DuplicateReservationException extends RuntimeException {

    public DuplicateReservationException(String message) {
        super(message);
    }

    public DuplicateReservationException(String message, Throwable cause) {
        super(message, cause);
    }
}
