package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventGuestApplication
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestApplicationId
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestApplicationState
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime

private const val CURRENT = """
    state.revision = (
        select max(history.revision) from EventGuestApplicationState history
        where history.eventId = state.eventId and history.applicationNumber = state.applicationNumber
    )
"""

private const val ROSTER = """
    select application as application, state as state, initial.changedAt as appliedAt,
        phone.lastDigits as lastDigits, link.optionalQuestion as question
    from EventGuestApplication application
    join EventGuestApplicationState state
      on state.eventId = application.eventId and state.applicationNumber = application.applicationNumber
    join EventGuestApplicationState initial on initial.eventId = application.eventId
      and initial.applicationNumber = application.applicationNumber and initial.revision = 1
    join EventGuestLink link on link.eventId = application.eventId and link.revision = application.linkRevision
    left join EventGuestPhone phone on phone.fingerprint = application.phoneFingerprint
    where application.eventId = :eventId and $CURRENT
"""

interface EventGuestApplicationRepository : JpaRepository<EventGuestApplication, EventGuestApplicationId> {
    @Query("select guest.eventId from EventGuestApplication guest where guest.publicCode = :code")
    fun findEventIdForReceipt(code: String): Long?

    @Query("select max(guest.applicationNumber) from EventGuestApplication guest where guest.eventId = :eventId")
    fun lastNumber(eventId: Long): Long?

    fun findByPublicCode(publicCode: String): EventGuestApplication?
    fun findByEventIdAndPhoneFingerprint(eventId: Long, phoneFingerprint: String): EventGuestApplication?
    fun existsByEventId(eventId: Long): Boolean

    @Query("$ROSTER order by initial.changedAt desc, application.applicationNumber desc")
    fun roster(eventId: Long): List<RosterEntry>

    @Query("$ROSTER and application.applicationNumber = :applicationNumber")
    fun rosterEntry(eventId: Long, applicationNumber: Long): RosterEntry?

    @Query("""
        select state.status from EventGuestApplicationState state
        where state.eventId = :eventId and state.applicationNumber = :applicationNumber and $CURRENT
    """)
    fun currentStatus(eventId: Long, applicationNumber: Long): ParticipantStatus?

    @Query("""
        select count(state) from EventGuestApplicationState state
        where state.eventId = :eventId and state.status = :status and $CURRENT
    """)
    fun countByEventIdAndStatus(eventId: Long, status: ParticipantStatus): Long

    @Query("""
        select (count(state) > 0) from EventGuestApplicationState state
        where state.eventId = :eventId and state.status in :statuses and $CURRENT
    """)
    fun existsByEventIdAndStatusIn(eventId: Long, statuses: Collection<ParticipantStatus>): Boolean

    @Query("""
        select state.eventId as eventId, count(state) as occupied
        from EventGuestApplicationState state
        where state.eventId in :eventIds and state.status = :status and $CURRENT
        group by state.eventId
    """)
    fun occupancy(eventIds: Collection<Long>, status: ParticipantStatus): List<GuestOccupancy>

    @Modifying
    @Query("""
        update EventGuestApplication guest set guest.phoneFingerprint = null,
            guest.name = null, guest.school = null, guest.crew = null, guest.answer = null
        where guest.phoneFingerprint is not null and guest.eventId in (
            select event.id from Event event where coalesce(event.endsAt, event.startsAt) < :cutoff
        )
    """)
    fun redactExpiredDetails(cutoff: LocalDateTime): Int

    interface RosterEntry {
        val application: EventGuestApplication
        val state: EventGuestApplicationState
        val appliedAt: LocalDateTime
        val lastDigits: String?
        val question: String?
    }

    interface GuestOccupancy {
        val eventId: Long
        val occupied: Long
    }
}
