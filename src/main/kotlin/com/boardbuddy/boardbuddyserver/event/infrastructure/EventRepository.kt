package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup.Companion.CREW_HOSTED_CODE
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Slice
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.util.Optional

@Repository
interface EventRepository : JpaRepository<Event, Long> {
    /** Filter before pagination; EXISTS prevents duplicates from memberships and allowed crews. */
    @EntityGraph(attributePaths = ["organizerGroup", "hostCrew", "parentEvent.hostCrew"])
    @Query("""
        select event from Event event left join event.parentEvent parent
        where :admin = true
           or (event.organizerGroup.publicCode <> '$CREW_HOSTED_CODE' and exists (
               select membership.id from EventOrganizerGroupMembership membership
               where membership.eventOrganizerGroup = event.organizerGroup and membership.account.id = :accountId))
           or (event.organizerGroup.publicCode = '$CREW_HOSTED_CODE' and exists (
               select member.id from CrewMembership member
               where member.account.id = :accountId
                 and member.status = com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus.ACTIVE
                 and member.crew.status = com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus.ACTIVE
                 and member.role in (com.boardbuddy.boardbuddyserver.crew.domain.CrewRole.CREW_CAPTAIN,
                                     com.boardbuddy.boardbuddyserver.crew.domain.CrewRole.CREW_MANAGER)
                 and (member.crew.id = coalesce(parent.hostCrew.id, event.hostCrew.id) or exists (
                     select invitation.id from EventCrewInvitation invitation
                     where invitation.event.id = coalesce(parent.id, event.id)
                       and invitation.crew = member.crew
                       and invitation.status = com.boardbuddy.boardbuddyserver.event.domain.EventCrewInvitationStatus.ACCEPTED))))
           or (:dashboard = false and (
               event.visibilityType in (com.boardbuddy.boardbuddyserver.event.domain.VisibilityType.PUBLIC,
                                        com.boardbuddy.boardbuddyserver.event.domain.VisibilityType.LINK_ONLY)
               or exists (select participant.id from EventParticipant participant
                          where participant.event = event and participant.account.id = :accountId
                            and participant.status in :visibleStatuses)
               or exists (select crewMember.id from CrewMembership crewMember join crewMember.crew crew
                          where crewMember.account.id = :accountId
                            and crewMember.status = com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus.ACTIVE
                            and $CREW_LIMITED_ELIGIBILITY)
           ))
        order by event.startsAt, event.id
    """)
    fun findVisible(
        @Param("accountId") accountId: Long,
        @Param("admin") admin: Boolean,
        @Param("dashboard") dashboard: Boolean,
        @Param("visibleStatuses") visibleStatuses: Collection<com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus>,
        pageable: Pageable
    ): Slice<Event>

    @Query("""
        select crew from CoreCrew crew, Event event left join event.parentEvent parent
        where event.id = :eventId and $CREW_LIMITED_ELIGIBILITY
    """)
    fun findEligibleCrews(@Param("eventId") eventId: Long): List<CoreCrew>

    @EntityGraph(attributePaths = ["organizerGroup", "hostCrew"])
    @Query("""
        select event from Event event
        where event.visibilityType = com.boardbuddy.boardbuddyserver.event.domain.VisibilityType.PUBLIC
          and event.status <> com.boardbuddy.boardbuddyserver.event.domain.EventStatus.DRAFT
          and event.status <> com.boardbuddy.boardbuddyserver.event.domain.EventStatus.CANCELLED
          and event.parentEvent is null
          and coalesce(event.endsAt, event.startsAt) >= :now
        order by event.startsAt, event.id
    """)
    fun findDiscoverable(@Param("now") now: java.time.LocalDateTime, pageable: Pageable): Slice<Event>

    fun findByStatus(status: EventStatus): List<Event>
    @EntityGraph(attributePaths = ["organizerGroup", "hostCrew", "parentEvent.hostCrew"])
    fun findByPublicCode(publicCode: String): Optional<Event>
    fun findByOrganizerGroupId(organizerGroupId: Long): List<Event>
    fun findByParentEventIdOrderByIdAsc(parentEventId: Long): List<Event>
    fun existsByParentEventId(parentEventId: Long): Boolean

    @Query("select event.parentEvent.id from Event event where event.id = :eventId")
    fun findParentId(@Param("eventId") eventId: Long): Optional<Long>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select event from Event event where event.id = :eventId")
    fun findByIdForUpdate(@Param("eventId") eventId: Long): Optional<Event>

    @Query("""
        select distinct event from Event event left join event.parentEvent parent
        where event.showOnSeasonCalendar = true
          and event.status <> com.boardbuddy.boardbuddyserver.event.domain.EventStatus.CANCELLED
          and (event.hostCrew.id = :crewId
               or (event.organizerGroup.publicCode = '$CREW_HOSTED_CODE' and parent.hostCrew.id = :crewId)
               or exists (select crew.id from CoreCrew crew where crew.id = :crewId and $CREW_LIMITED_ELIGIBILITY))
          and event.startsAt <= :toEnd
          and coalesce(event.endsAt, event.startsAt) >= :fromStart
        order by event.startsAt asc, event.id asc
    """)
    fun findSeasonCalendarEvents(
        @Param("crewId") crewId: Long,
        @Param("fromStart") fromStart: java.time.LocalDateTime,
        @Param("toEnd") toEnd: java.time.LocalDateTime
    ): List<Event>
}

// Reuse the same eligibility rule for event reads, listing, and Groupize.
private const val CREW_LIMITED_ELIGIBILITY = """
    event.visibilityType = com.boardbuddy.boardbuddyserver.event.domain.VisibilityType.CREW_LIMITED
    and (
        (event.organizerGroup.publicCode <> '$CREW_HOSTED_CODE' and exists (
            select allowed.id from EventAllowedCrew allowed
            where allowed.event = event and allowed.crew = crew
        ))
        or (event.organizerGroup.publicCode = '$CREW_HOSTED_CODE' and (
            crew.id = coalesce(parent.hostCrew.id, event.hostCrew.id)
            or ((event.kusbfAssociated = false or crew.affiliatedSchool is not null) and exists (
                select invitation.id from EventCrewInvitation invitation
                where invitation.event.id = coalesce(parent.id, event.id)
                  and invitation.crew = crew
                  and invitation.status = com.boardbuddy.boardbuddyserver.event.domain.EventCrewInvitationStatus.ACCEPTED
            ))
        ))
    )
"""
