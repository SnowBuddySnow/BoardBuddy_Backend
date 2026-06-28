package com.boardbuddy.boardbuddyserver.account.application;

public class InvalidPhoneVerificationCodeException extends IllegalArgumentException {
    public InvalidPhoneVerificationCodeException() {
        super("Invalid phone verification code");
    }
}
