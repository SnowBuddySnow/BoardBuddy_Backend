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
        val prefix = publicCodePrefix()
        if (!prefix.matches(Regex("[A-Z]{2}"))) {
            throw IllegalStateException("Public code prefix must contain exactly two uppercase letters")
        }
        val value = StringBuilder(prefix).append('-')
        for (index in 0 until RANDOM_LENGTH) {
            value.append(ALPHABET[RANDOM.nextInt(ALPHABET.size)])
        }
        publicCode = value.toString()
    }

    companion object {
        private val RANDOM = SecureRandom()
        private val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray()
        private const val RANDOM_LENGTH = 8
    }
}
