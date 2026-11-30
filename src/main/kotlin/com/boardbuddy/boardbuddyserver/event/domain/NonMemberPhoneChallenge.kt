package com.boardbuddy.boardbuddyserver.event.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDateTime

enum class NonMemberPhoneChallengePurpose {
    EVENT_APPLY,
    EVENT_LOOKUP
}

@Entity
@Table(name = "non_member_phone_challenges")
class NonMemberPhoneChallenge(
    @Id
    @Column(nullable = false, length = 36, columnDefinition = "CHAR(36)")
    var id: String,

    @Column(name = "event_id", nullable = false)
    var eventId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var purpose: NonMemberPhoneChallengePurpose,

    @Column(name = "receipt_code", length = 11, columnDefinition = "CHAR(11)")
    var receiptCode: String? = null,

    @Column(name = "normalized_phone_number", nullable = false, length = 20)
    var normalizedPhoneNumber: String,

    @Column(name = "phone_fingerprint", nullable = false, length = 64)
    var phoneFingerprint: String,

    @Column(name = "code_hash", length = 64)
    var codeHash: String?,

    @Column(name = "created_at", nullable = false)
    var createdAt: LocalDateTime,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: LocalDateTime,

    @Column(name = "failed_attempts", nullable = false)
    var failedAttempts: Int = 0,

    @Column(name = "proof_hash", length = 64)
    var proofHash: String? = null,

    @Column(name = "proof_expires_at")
    var proofExpiresAt: LocalDateTime? = null
)
