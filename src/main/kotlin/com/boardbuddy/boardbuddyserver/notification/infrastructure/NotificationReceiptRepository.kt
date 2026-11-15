package com.boardbuddy.boardbuddyserver.notification.infrastructure

import com.boardbuddy.boardbuddyserver.notification.domain.NotificationReceipt
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationReceiptId
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface NotificationReceiptRepository : JpaRepository<NotificationReceipt, NotificationReceiptId> {
    fun findAllByNotification_IdIn(notificationIds: Collection<Long>): List<NotificationReceipt>
    fun findAllByAccount_IdOrderByCreatedAtAsc(accountId: Long): List<NotificationReceipt>
    fun findAllByAccount_IdAndNotification_IdIn(accountId: Long, notificationIds: Collection<Long>): List<NotificationReceipt>
    fun findByAccount_IdAndNotification_Id(accountId: Long, notificationId: Long): Optional<NotificationReceipt>
}
