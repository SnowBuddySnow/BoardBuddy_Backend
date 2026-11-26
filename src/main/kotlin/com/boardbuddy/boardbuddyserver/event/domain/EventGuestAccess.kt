package com.boardbuddy.boardbuddyserver.event.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDateTime

@Entity
@Table(name = "event_guest_access")
class EventGuestAccess(
    @Id
    @Column(name = "event_id", nullable = false)
    val eventId: Long,

    @Column(name = "link_hash", nullable = false, length = 64)
    var linkHash: String,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: LocalDateTime,

    @Column(name = "optional_question", length = 160)
    var optionalQuestion: String? = null
)
