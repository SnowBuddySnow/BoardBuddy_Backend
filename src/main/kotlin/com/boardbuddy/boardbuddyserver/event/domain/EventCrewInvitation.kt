package com.boardbuddy.boardbuddyserver.event.domain

import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table

enum class EventCrewInvitationStatus {
    PENDING,
    ACCEPTED,
    DECLINED
}

@Entity
@Table(name = "event_crew_invitations")
class EventCrewInvitation(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    val event: Event,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "crew_id", nullable = false)
    val crew: CoreCrew,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: EventCrewInvitationStatus = EventCrewInvitationStatus.PENDING
)
