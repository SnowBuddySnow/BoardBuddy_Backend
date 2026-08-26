package com.boardbuddy.boardbuddyserver.crew.application

import java.security.SecureRandom

internal object CrewPinGenerator {
    private val RANDOM = SecureRandom()

    fun generate(): String {
        return String.format("%04d", RANDOM.nextInt(10_000))
    }
}
