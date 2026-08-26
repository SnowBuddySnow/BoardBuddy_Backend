package com.boardbuddy.boardbuddyserver.notification.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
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
    name = "notification_account_targets",
    uniqueConstraints = [
        UniqueConstraint(name = "uq_notification_account_target", columnNames = ["notification_id", "account_id"])
    ]
)
class NotificationAccountTarget(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "notification_id", nullable = false)
    var notification: NotificationMessage,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    var account: Account
) {
    constructor(notification: NotificationMessage, account: Account) : this(
        id = null,
        notification = notification,
        account = account
    )
}
