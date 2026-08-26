package com.boardbuddy.boardbuddyserver.notification.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.IdClass
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import org.hibernate.annotations.CreationTimestamp
import java.time.LocalDateTime

@Entity
@Table(name = "notification_receipts")
@IdClass(NotificationReceiptId::class)
class NotificationReceipt(
    @Id
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "notification_id")
    var notification: NotificationMessage? = null,

    @Id
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id")
    var account: Account? = null,

    @Column(name = "read_at")
    var readAt: LocalDateTime? = null,

    @Column(name = "dismissed_at")
    var dismissedAt: LocalDateTime? = null,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null
) {
    constructor(notification: NotificationMessage, account: Account, readAt: LocalDateTime?) : this(
        notification = notification,
        account = account,
        readAt = readAt,
        dismissedAt = null,
        createdAt = null
    )

    fun markRead(now: LocalDateTime) {
        if (readAt == null) {
            readAt = now
        }
    }
}
