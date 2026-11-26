package com.boardbuddy.boardbuddyserver.event.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDateTime

@Entity
@Table(name = "event_guest_phone_challenges")
class EventGuestPhoneChallenge(
    @Id @Column(columnDefinition = "CHAR(36)", nullable = false)
    val id: String,

    @Column(name = "event_id", nullable = false)
    val eventId: Long,

    @Column(name = "link_revision")
    val linkRevision: Long?,

    @Column(name = "application_number")
    val applicationNumber: Long?,

    @Column(name = "phone_fingerprint", nullable = false, length = 64)
    val phoneFingerprint: String,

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
