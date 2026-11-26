package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventGuestAccess
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface EventGuestAccessRepository : JpaRepository<EventGuestAccess, Long> {
    @Query("select access.eventId from EventGuestAccess access where access.linkHash = :linkHash")
    fun findEventIdForLink(linkHash: String): Long?
}
