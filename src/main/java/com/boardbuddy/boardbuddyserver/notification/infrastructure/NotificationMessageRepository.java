package com.boardbuddy.boardbuddyserver.notification.infrastructure;

import com.boardbuddy.boardbuddyserver.notification.domain.NotificationMessage;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.time.LocalDateTime;
import java.util.List;

public interface NotificationMessageRepository extends JpaRepository<NotificationMessage, Long> {
    @Query("""
        select distinct n from NotificationMessage n
        where n.publishedAt <= :now and (n.expiresAt is null or n.expiresAt > :now)
          and (n.audienceType = com.boardbuddy.boardbuddyserver.notification.domain.NotificationAudienceType.GLOBAL
            or (n.audienceType = com.boardbuddy.boardbuddyserver.notification.domain.NotificationAudienceType.ACCOUNT and n.audienceId = :accountId)
            or (n.audienceType = com.boardbuddy.boardbuddyserver.notification.domain.NotificationAudienceType.CREW and n.audienceId in :crewIds))
        order by n.publishedAt desc, n.id desc
        """)
    List<NotificationMessage> findVisible(@Param("accountId") Long accountId, @Param("crewIds") List<Long> crewIds,
                                          @Param("now") LocalDateTime now, Pageable pageable);
}
