package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventGuestLink
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestLinkId
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface EventGuestLinkRepository : JpaRepository<EventGuestLink, EventGuestLinkId> {
    @Query("select link.eventId from EventGuestLink link where link.tokenHash = :tokenHash")
    fun findEventIdForToken(tokenHash: String): Long?

    @Query("select max(link.revision) from EventGuestLink link where link.eventId = :eventId")
    fun lastRevision(eventId: Long): Long?

    fun findByEventIdAndRevokedAtIsNull(eventId: Long): EventGuestLink?
}
