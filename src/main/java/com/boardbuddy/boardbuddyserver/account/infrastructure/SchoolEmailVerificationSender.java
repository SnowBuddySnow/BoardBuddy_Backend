package com.boardbuddy.boardbuddyserver.account.infrastructure;

public interface SchoolEmailVerificationSender {
    default boolean isConfigured() {
        return true;
    }

    void send(String email, String schoolName, String code, String activationLink, long expiresInSeconds);
}
