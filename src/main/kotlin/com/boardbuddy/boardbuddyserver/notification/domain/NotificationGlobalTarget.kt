package com.boardbuddy.boardbuddyserver.notification.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.MapsId
import jakarta.persistence.OneToOne
import jakarta.persistence.Table

@Entity
@Table(name = "notification_global_targets")
class NotificationGlobalTarget(
    @Id
    @Column(name = "notification_id")
    var notificationId: Long? = null,

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "notification_id", nullable = false)
    var notification: NotificationMessage? = null
) {
    constructor(notification: NotificationMessage) : this(
        notificationId = null,
        notification = notification
    )
}
