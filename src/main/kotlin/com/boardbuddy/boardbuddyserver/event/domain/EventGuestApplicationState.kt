package com.boardbuddy.boardbuddyserver.event.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.Table
import java.io.Serializable
import java.time.LocalDateTime

data class EventGuestApplicationStateId(
    var eventId: Long = 0, var applicationNumber: Long = 0, var revision: Long = 0
) : Serializable

@Entity
@Table(name = "event_guest_application_states")
@IdClass(EventGuestApplicationStateId::class)
class EventGuestApplicationState(
    @Id @Column(name = "event_id")
    val eventId: Long,
    @Id @Column(name = "application_number")
    val applicationNumber: Long,
    @Id
    val revision: Long,
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    val status: ParticipantStatus,
    @Column(name = "changed_at", nullable = false)
    val changedAt: LocalDateTime,
    @Column(name = "changed_by_account_id")
    val changedByAccountId: Long?
)
