package com.boardbuddy.boardbuddyserver.notification.infrastructure;

import com.boardbuddy.boardbuddyserver.notification.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface NotificationReceiptRepository extends JpaRepository<NotificationReceipt, NotificationReceiptId> {
    List<NotificationReceipt> findAllByAccount_IdAndNotification_IdIn(Long accountId, Collection<Long> notificationIds);
    Optional<NotificationReceipt> findByAccount_IdAndNotification_Id(Long accountId, Long notificationId);
}
