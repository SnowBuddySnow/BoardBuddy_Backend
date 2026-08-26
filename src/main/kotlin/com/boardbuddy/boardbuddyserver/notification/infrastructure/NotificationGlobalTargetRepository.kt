package com.boardbuddy.boardbuddyserver.notification.infrastructure

import com.boardbuddy.boardbuddyserver.notification.domain.NotificationGlobalTarget
import org.springframework.data.jpa.repository.JpaRepository

interface NotificationGlobalTargetRepository : JpaRepository<NotificationGlobalTarget, Long>
