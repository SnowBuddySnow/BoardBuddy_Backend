package com.boardbuddy.boardbuddyserver.notification.infrastructure

import com.boardbuddy.boardbuddyserver.notification.domain.NotificationCrewTarget
import org.springframework.data.jpa.repository.JpaRepository

interface NotificationCrewTargetRepository : JpaRepository<NotificationCrewTarget, Long> {
    fun existsByNotification_IdAndCrew_IdIn(notificationId: Long, crewIds: Collection<Long>): Boolean
}
