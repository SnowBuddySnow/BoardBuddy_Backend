package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

@Repository
interface EventOrganizerGroupRepository : JpaRepository<EventOrganizerGroup, Long> {
    fun findAllByCrewHostedFalse(): List<EventOrganizerGroup>
}
