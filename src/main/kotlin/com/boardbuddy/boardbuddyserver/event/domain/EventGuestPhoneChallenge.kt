package com.boardbuddy.boardbuddyserver.event.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDateTime

@Entity
@Table(name = "event_guest_phone_challenges")
class EventGuestPhoneChallenge(
    @Id
    @Column(columnDefinition = "CHAR(36)", nullable = false)
    val id: String,

    @Column(name = "event_id", nullable = false)
    val eventId: Long,

    @Column(name = "link_hash", nullable = false, length = 64)
    val linkHash: String,

    @Column(name = "phone_hash", nullable = false, length = 64)
    val phoneHash: String,

    @Column(name = "receipt_code", length = 11)
    val receiptCode: String? = null,

    @Column(name = "code_hash", length = 64)
    var codeHash: String?,

    @Column(name = "created_at", nullable = false)
    val createdAt: LocalDateTime,

    @Column(name = "expires_at", nullable = false)
    val expiresAt: LocalDateTime,

    @Column(name = "failed_attempts", nullable = false)
    var failedAttempts: Int = 0,

    @Column(name = "proof_hash", length = 64)
    var proofHash: String? = null,

    @Column(name = "proof_expires_at")
    var proofExpiresAt: LocalDateTime? = null
)
