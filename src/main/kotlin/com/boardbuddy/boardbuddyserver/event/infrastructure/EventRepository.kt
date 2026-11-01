package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.util.Optional

@Repository
interface EventRepository : JpaRepository<Event, Long> {
    fun findByStatus(status: EventStatus): List<Event>
    fun findByOrganizerGroupId(organizerGroupId: Long): List<Event>
    fun findByParentEventIdOrderByIdAsc(parentEventId: Long): List<Event>
    fun existsByParentEventId(parentEventId: Long): Boolean

    @Query("select event.parentEvent.id from Event event where event.id = :eventId")
    fun findParentId(@Param("eventId") eventId: Long): Optional<Long>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select event from Event event where event.id = :eventId")
    fun findByIdForUpdate(@Param("eventId") eventId: Long): Optional<Event>
}
