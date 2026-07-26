package com.boardbuddy.boardbuddyserver.event.application;

public class ConsentDeadlineExpiredException extends IllegalStateException {
    public ConsentDeadlineExpiredException(String message) {
        super(message);
    }
}
