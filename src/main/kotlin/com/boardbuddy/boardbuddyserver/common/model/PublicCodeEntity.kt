package com.boardbuddy.boardbuddyserver.common.model

import jakarta.persistence.Column
import jakarta.persistence.MappedSuperclass
import jakarta.persistence.PrePersist
import java.security.SecureRandom

@MappedSuperclass
abstract class PublicCodeEntity {

    @Column(name = "public_code", nullable = false, updatable = false, unique = true, length = 11)
    var publicCode: String? = null
        protected set

    protected abstract fun publicCodePrefix(): String

    @PrePersist
    protected open fun ensurePublicCode() {
        if (publicCode != null) {
            return
        }
        publicCode = generatePublicCode(publicCodePrefix())
    }

    companion object {
        private val RANDOM = SecureRandom()
        private val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray()
        private const val RANDOM_LENGTH = 8

        fun generatePublicCode(prefix: String): String {
            check(prefix.matches(Regex("[A-Z]{2}"))) { "Public code prefix must contain exactly two uppercase letters" }
            return buildString {
                append(prefix).append('-')
                repeat(RANDOM_LENGTH) { append(ALPHABET[RANDOM.nextInt(ALPHABET.size)]) }
            }
        }
    }
}
