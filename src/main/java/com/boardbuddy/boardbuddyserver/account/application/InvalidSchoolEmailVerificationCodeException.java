package com.boardbuddy.boardbuddyserver.account.application;

public class InvalidSchoolEmailVerificationCodeException extends RuntimeException {
    public InvalidSchoolEmailVerificationCodeException() {
        super("Invalid school email verification code");
    }
}
