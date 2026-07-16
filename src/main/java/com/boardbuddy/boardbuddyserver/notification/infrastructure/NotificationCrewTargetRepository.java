package com.boardbuddy.boardbuddyserver.notification.infrastructure;

import com.boardbuddy.boardbuddyserver.notification.domain.NotificationCrewTarget;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationCrewTargetRepository extends JpaRepository<NotificationCrewTarget, Long> {
    boolean existsByNotification_IdAndCrew_IdIn(Long notificationId, java.util.Collection<Long> crewIds);
}
