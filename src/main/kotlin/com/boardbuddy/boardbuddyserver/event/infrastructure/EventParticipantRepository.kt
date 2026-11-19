package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.time.LocalDateTime
import java.util.Optional

@Repository
interface EventParticipantRepository : JpaRepository<EventParticipant, Long> {
    interface Occupancy {
        val eventId: Long
        val occupied: Long
    }

    @Query("""
        select participant.event.id as eventId,
               sum(case when
                   (participant.event.groupizeEnabled = true and participant.status in :pool)
                   or (participant.event.groupizeEnabled = false and (
                       participant.status = com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus.JOINED
                       or (participant.status = com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus.CONSENT_PENDING
                           and participant.consentTargetStatus = com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus.JOINED)
                   )) then 1 else 0 end) as occupied
        from EventParticipant participant where participant.event.id in :eventIds
        group by participant.event.id
    """)
    fun occupancyForEvents(@Param("eventIds") eventIds: Collection<Long>,
                           @Param("pool") pool: Collection<ParticipantStatus>): List<Occupancy>

    fun findByAccountIdAndEventIdIn(accountId: Long, eventIds: Collection<Long>): List<EventParticipant>

    @Query("select assignment.childEvent.id from EventGroupAssignment assignment where assignment.account.id = :accountId and assignment.childEvent.id in :eventIds")
    fun assignedChildIds(@Param("accountId") accountId: Long, @Param("eventIds") eventIds: Collection<Long>): List<Long>

    fun countByEventIdAndStatus(eventId: Long, status: ParticipantStatus): Long
    fun findByEventIdAndAccountId(eventId: Long, accountId: Long): Optional<EventParticipant>
    fun findAllByAccountIdOrderByJoinedAtAsc(accountId: Long): List<EventParticipant>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select participant
        from EventParticipant participant
        where participant.event.id = :eventId
          and participant.account.id = :accountId
    """)
    fun findByEventIdAndAccountIdForUpdate(
        @Param("eventId") eventId: Long,
        @Param("accountId") accountId: Long
    ): Optional<EventParticipant>

    fun findByEventIdAndAccountIdAndStatus(
        eventId: Long,
        accountId: Long,
        status: ParticipantStatus
    ): Optional<EventParticipant>

    fun findByEventId(eventId: Long): List<EventParticipant>
    fun countByEventIdAndStatusIn(eventId: Long, statuses: Collection<ParticipantStatus>): Long
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select participant
        from EventParticipant participant
        where participant.event.parentEvent.id = :parentEventId
          and participant.account.id = :accountId
        order by participant.id
    """)
    fun findSubeventParticipationsForUpdate(
        @Param("parentEventId") parentEventId: Long,
        @Param("accountId") accountId: Long
    ): List<EventParticipant>

    @Query("select (count(assignment) > 0) from EventGroupAssignment assignment where assignment.childEvent.id = :eventId and assignment.account.id = :accountId")
    fun hasGroupizeAssignment(@Param("eventId") eventId: Long, @Param("accountId") accountId: Long): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select participant from EventParticipant participant where participant.event.id in :eventIds order by participant.id")
    fun findForGroupizeUpdate(@Param("eventIds") eventIds: Collection<Long>): List<EventParticipant>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select participant from EventParticipant participant where participant.paymentCreditParticipant.id = :sourceId order by participant.event.id, participant.id")
    fun findByPaymentCreditSourceForUpdate(@Param("sourceId") sourceId: Long): List<EventParticipant>
    fun existsByEventIdAndAccountIdAndStatus(eventId: Long, accountId: Long, status: ParticipantStatus): Boolean
    fun existsByEventIdAndAccountIdAndStatusIn(
        eventId: Long,
        accountId: Long,
        statuses: Collection<ParticipantStatus>
    ): Boolean

    fun existsByEventId(eventId: Long): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select participant
        from EventParticipant participant
        where participant.status = :status
          and participant.consentDueAt <= :consentDueAt
    """)
    fun findExpiredForUpdate(
        @Param("status") status: ParticipantStatus,
        @Param("consentDueAt") consentDueAt: LocalDateTime
    ): List<EventParticipant>

    @Query("""
        select count(participant)
        from EventParticipant participant
        where participant.event.id = :eventId
          and (
            participant.status = com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus.JOINED
            or (
              participant.status = com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus.CONSENT_PENDING
              and participant.consentTargetStatus = com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus.JOINED
            )
          )
    """)
    fun countCapacityOccupyingByEventId(@Param("eventId") eventId: Long): Long

    @Query("""
        select count(participant)
        from EventParticipant participant
        join CrewMembership membership on membership.account = participant.account
        where participant.event.id = :eventId
          and (
            participant.status = :participantStatus
            or (
              participant.status = com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus.CONSENT_PENDING
              and participant.consentTargetStatus = :participantStatus
            )
          )
          and membership.crew.id = :crewId
          and membership.status = com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus.ACTIVE
    """)
    fun countJoinedByEventIdAndCrewId(
        @Param("eventId") eventId: Long,
        @Param("crewId") crewId: Long,
        @Param("participantStatus") participantStatus: ParticipantStatus
    ): Long
}
