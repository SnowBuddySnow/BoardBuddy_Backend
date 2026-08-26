package com.boardbuddy.boardbuddyserver.notification.domain

import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint

@Entity
@Table(
    name = "notification_crew_targets",
    uniqueConstraints = [
        UniqueConstraint(name = "uq_notification_crew_target", columnNames = ["notification_id", "crew_id"])
    ]
)
class NotificationCrewTarget(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "notification_id", nullable = false)
    var notification: NotificationMessage,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "crew_id", nullable = false)
    var crew: CoreCrew
) {
    constructor(notification: NotificationMessage, crew: CoreCrew) : this(
        id = null,
        notification = notification,
        crew = crew
    )
}
