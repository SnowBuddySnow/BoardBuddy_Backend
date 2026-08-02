package com.boardbuddy.boardbuddyserver.common.model;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PrePersist;
import lombok.Getter;

import java.security.SecureRandom;

@MappedSuperclass
@Getter
public abstract class PublicCodeEntity {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray();
    private static final int RANDOM_LENGTH = 8;

    @Column(name = "public_code", nullable = false, updatable = false, unique = true, length = 11)
    private String publicCode;

    protected abstract String publicCodePrefix();

    @PrePersist
    protected void ensurePublicCode() {
        if (publicCode != null) {
            return;
        }
        String prefix = publicCodePrefix();
        if (prefix == null || !prefix.matches("[A-Z]{2}")) {
            throw new IllegalStateException("Public code prefix must contain exactly two uppercase letters");
        }
        StringBuilder value = new StringBuilder(prefix).append('-');
        for (int index = 0; index < RANDOM_LENGTH; index++) {
            value.append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]);
        }
        publicCode = value.toString();
    }
}
