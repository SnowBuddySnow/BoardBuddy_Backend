package com.boardbuddy.boardbuddyserver.account.infrastructure;

public class SchoolEmailVerificationUnavailableException extends RuntimeException {
    public SchoolEmailVerificationUnavailableException(String message) {
        super(message);
    }

    public SchoolEmailVerificationUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
