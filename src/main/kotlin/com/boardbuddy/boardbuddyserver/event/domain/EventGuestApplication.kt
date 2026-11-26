package com.boardbuddy.boardbuddyserver.event.domain

import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.Table
import java.io.Serializable

data class EventGuestApplicationId(var eventId: Long = 0, var applicationNumber: Long = 0) : Serializable

@Entity
@Table(name = "event_guest_applications")
@IdClass(EventGuestApplicationId::class)
class EventGuestApplication(
    @Id @Column(name = "event_id")
    val eventId: Long,
    @Id @Column(name = "application_number")
    val applicationNumber: Long,
    @Column(name = "link_revision", nullable = false)
    val linkRevision: Long,
    @Column(name = "phone_fingerprint", length = 64)
    var phoneFingerprint: String?,
    @Column(length = 100)
    var name: String?,
    @Column(length = 120)
    var school: String?,
    @Column(length = 120)
    var crew: String?,
    @Column(length = 500)
    var answer: String?,
    @Column(name = "privacy_version", nullable = false)
    val privacyVersion: Int
) : PublicCodeEntity() {
    override fun publicCodePrefix() = "EG"

    companion object {
        val ACTIVE_STATUSES = listOf(ParticipantStatus.JOINED, ParticipantStatus.PENDING)
    }
}
