package com.boardbuddy.boardbuddyserver.event.domain

import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDateTime

@Entity
@Table(name = "event_guest_applications")
class EventGuestApplication(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,
    @Column(name = "event_id", nullable = false)
    val eventId: Long,
    @Column(name = "phone_hash", length = 64)
    var phoneHash: String?,
    @Column(name = "phone_last_digits", length = 4)
    var phoneLastDigits: String?,
    @Column(length = 100)
    var name: String?,
    @Column(length = 120)
    var school: String?,
    @Column(length = 120)
    var crew: String?,
    @Column(length = 160)
    var question: String?,
    @Column(length = 500)
    var answer: String?,
    @Column(name = "privacy_version", nullable = false)
    val privacyVersion: Int,
    @Column(name = "applied_at", nullable = false)
    val appliedAt: LocalDateTime,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: ParticipantStatus
) : PublicCodeEntity() {
    override fun publicCodePrefix() = "EG"

    companion object {
        val ACTIVE_STATUSES = listOf(ParticipantStatus.JOINED, ParticipantStatus.PENDING)
    }
}
