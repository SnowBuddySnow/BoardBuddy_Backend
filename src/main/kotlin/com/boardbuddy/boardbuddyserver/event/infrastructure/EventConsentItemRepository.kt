package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem
import org.springframework.data.jpa.repository.JpaRepository

interface EventConsentItemRepository : JpaRepository<EventConsentItem, Long> {
    fun existsByEventIdAndRequiredTrue(eventId: Long): Boolean

    fun findByEventIdOrderByDisplayOrderAscIdAsc(eventId: Long): List<EventConsentItem>
    fun countByEventId(eventId: Long): Long
    fun deleteByEventId(eventId: Long)
}
