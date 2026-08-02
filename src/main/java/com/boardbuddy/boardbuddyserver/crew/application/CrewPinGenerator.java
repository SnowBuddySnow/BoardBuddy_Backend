package com.boardbuddy.boardbuddyserver.crew.application;

import java.security.SecureRandom;

final class CrewPinGenerator {

    private static final SecureRandom RANDOM = new SecureRandom();

    private CrewPinGenerator() {
    }

    static String generate() {
        return String.format("%04d", RANDOM.nextInt(10_000));
    }
}
