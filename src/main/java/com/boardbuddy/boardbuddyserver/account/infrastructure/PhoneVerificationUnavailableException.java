package com.boardbuddy.boardbuddyserver.account.infrastructure;

public class PhoneVerificationUnavailableException extends RuntimeException {
    public PhoneVerificationUnavailableException(String message) { super(message); }
}
