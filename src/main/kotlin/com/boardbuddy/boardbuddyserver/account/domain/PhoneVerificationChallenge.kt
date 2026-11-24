package com.boardbuddy.boardbuddyserver.account.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

@Entity
@Table(name = "phone_verification_challenges")
class PhoneVerificationChallenge(
    @Id
    @Column(length = 36)
    var id: String,

    @Enumerated(EnumType.STRING)
    @Column(name = "purpose", nullable = false, length = 30)
    var purpose: PhoneVerificationPurpose = PhoneVerificationPurpose.ACCOUNT_SIGNUP,

    @Column(name = "requested_account_id")
    var requestedAccountId: Long? = null,

    @Column(name = "guest_invitation_id", length = 36)
    var guestInvitationId: String? = null,

    @Column(name = "normalized_phone_number", nullable = false, length = 20)
    var normalizedPhoneNumber: String,

    @Column(name = "code_hash", nullable = false, length = 64)
    var codeHash: String,

    @Column(name = "failed_attempts", nullable = false)
    var failedAttempts: Int = 0,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: LocalDateTime,

    @Column(name = "verified_at")
    var verifiedAt: LocalDateTime? = null,

    @Column(name = "consumed_at")
    var consumedAt: LocalDateTime? = null,

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null,

    @Version
    @Column(nullable = false)
    var version: Long? = null
) {
    fun recordFailedAttempt() {
        failedAttempts++
    }

    fun markVerified(now: LocalDateTime) {
        verifiedAt = now
    }

    fun markConsumed(now: LocalDateTime) {
        consumedAt = now
    }
}
