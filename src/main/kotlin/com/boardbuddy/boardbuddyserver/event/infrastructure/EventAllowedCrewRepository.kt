package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventAllowedCrew
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

@Repository
interface EventAllowedCrewRepository : JpaRepository<EventAllowedCrew, Long> {
    fun findByEventId(eventId: Long): List<EventAllowedCrew>
    fun existsByEventIdAndCrewId(eventId: Long, crewId: Long): Boolean
    fun deleteByEventId(eventId: Long)
}
