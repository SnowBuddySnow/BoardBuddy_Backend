package com.boardbuddy.boardbuddyserver.event.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.LocalDateTime

@Entity
@Table(name = "event_participant_consents")
class EventParticipantConsent(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_participant_id", nullable = false)
    var participant: EventParticipant,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "consent_item_id", nullable = false)
    var consentItem: EventConsentItem,

    @Column
    var agreed: Boolean? = null,

    @Column(name = "response_text", columnDefinition = "TEXT")
    var responseText: String? = null,

    @Column(name = "document_version", nullable = false)
    var documentVersion: Int,

    @Column(name = "title_snapshot", nullable = false, length = 200)
    var titleSnapshot: String,

    @Column(name = "content_snapshot", nullable = false, columnDefinition = "TEXT")
    var contentSnapshot: String,

    @Column(name = "content_hash", nullable = false, length = 64)
    var contentHash: String,

    @Column(name = "responded_at", nullable = false)
    var respondedAt: LocalDateTime,

    @Column(name = "ip_address", length = 45)
    var ipAddress: String? = null,

    @Column(name = "user_agent", length = 500)
    var userAgent: String? = null
)
