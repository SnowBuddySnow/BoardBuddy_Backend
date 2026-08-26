package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupCrew
import org.springframework.data.jpa.repository.JpaRepository

interface EventOrganizerGroupCrewRepository : JpaRepository<EventOrganizerGroupCrew, Long> {
    fun findByEventOrganizerGroupId(groupId: Long): List<EventOrganizerGroupCrew>
    fun existsByEventOrganizerGroupIdAndCrewId(groupId: Long, crewId: Long): Boolean
    fun deleteByEventOrganizerGroupIdAndCrewId(groupId: Long, crewId: Long)
}
