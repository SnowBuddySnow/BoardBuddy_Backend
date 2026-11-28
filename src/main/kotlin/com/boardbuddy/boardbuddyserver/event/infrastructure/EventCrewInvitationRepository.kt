package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventCrewInvitation
import com.boardbuddy.boardbuddyserver.event.domain.EventCrewInvitationStatus
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository

interface EventCrewInvitationRepository : JpaRepository<EventCrewInvitation, Long> {
    fun findByEventIdAndCrewId(eventId: Long, crewId: Long): EventCrewInvitation?

    fun findByEventIdAndStatus(eventId: Long, status: EventCrewInvitationStatus): EventCrewInvitation?

    @EntityGraph(attributePaths = ["crew"])
    fun findByEventIdInAndStatus(
        eventIds: Collection<Long>,
        status: EventCrewInvitationStatus
    ): List<EventCrewInvitation>

    @EntityGraph(attributePaths = ["crew"])
    fun findByEventIdOrderByIdDesc(eventId: Long): List<EventCrewInvitation>

    @EntityGraph(attributePaths = ["event", "event.hostCrew", "crew"])
    fun findByCrewIdInAndStatusOrderByIdDesc(
        crewIds: Collection<Long>,
        status: EventCrewInvitationStatus
    ): List<EventCrewInvitation>
}
