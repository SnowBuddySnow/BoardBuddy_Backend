package com.boardbuddy.boardbuddyserver.account.infrastructure;

public interface SchoolEmailVerificationSender {
    void send(String email, String schoolName, String code, String activationLink, long expiresInSeconds);
}
