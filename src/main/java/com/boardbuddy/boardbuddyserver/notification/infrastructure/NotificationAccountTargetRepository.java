package com.boardbuddy.boardbuddyserver.notification.infrastructure;

import com.boardbuddy.boardbuddyserver.notification.domain.NotificationAccountTarget;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationAccountTargetRepository extends JpaRepository<NotificationAccountTarget, Long> {
    boolean existsByNotification_IdAndAccount_Id(Long notificationId, Long accountId);
}
