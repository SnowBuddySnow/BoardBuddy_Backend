package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EventConsentItemRepository extends JpaRepository<EventConsentItem, Long> {
    List<EventConsentItem> findByEventIdOrderByDisplayOrderAscIdAsc(Long eventId);
    long countByEventId(Long eventId);
    void deleteByEventId(Long eventId);
}
