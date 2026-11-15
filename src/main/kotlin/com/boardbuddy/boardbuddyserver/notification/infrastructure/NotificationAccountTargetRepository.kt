package com.boardbuddy.boardbuddyserver.notification.infrastructure

import com.boardbuddy.boardbuddyserver.notification.domain.NotificationAccountTarget
import org.springframework.data.jpa.repository.JpaRepository

interface NotificationAccountTargetRepository : JpaRepository<NotificationAccountTarget, Long> {
    fun findAllByNotificationIdIn(notificationIds: Collection<Long>): List<NotificationAccountTarget>
    fun findAllByAccountIdOrderByNotificationPublishedAtAsc(accountId: Long): List<NotificationAccountTarget>
    fun existsByNotification_IdAndAccount_Id(notificationId: Long, accountId: Long): Boolean
}
