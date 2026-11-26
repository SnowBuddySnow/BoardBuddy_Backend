package com.boardbuddy.boardbuddyserver.event.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.Table
import java.io.Serializable
import java.time.LocalDateTime

data class EventGuestLinkId(var eventId: Long = 0, var revision: Long = 0) : Serializable

@Entity
@Table(name = "event_guest_links")
@IdClass(EventGuestLinkId::class)
class EventGuestLink(
    @Id @Column(name = "event_id")
    val eventId: Long,

    @Id
    val revision: Long,

    @Column(name = "token_hash", nullable = false, length = 64)
    val tokenHash: String,

    @Column(name = "issued_at", nullable = false)
    val issuedAt: LocalDateTime,

    @Column(name = "expires_at", nullable = false)
    val expiresAt: LocalDateTime,

    @Column(name = "optional_question", length = 160)
    val optionalQuestion: String?,

    @Column(name = "revoked_at")
    var revokedAt: LocalDateTime? = null
)
