package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventGuestApplication
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime

interface EventGuestApplicationRepository : JpaRepository<EventGuestApplication, Long> {
    @Query("select guest.eventId from EventGuestApplication guest where guest.publicCode = :code")
    fun findEventIdForReceipt(code: String): Long?

    fun findByPublicCode(publicCode: String): EventGuestApplication?
    fun findByEventIdAndPhoneHash(eventId: Long, phoneHash: String): EventGuestApplication?
    fun findByEventIdOrderByAppliedAtDescIdDesc(eventId: Long): List<EventGuestApplication>
    fun countByEventIdAndStatus(eventId: Long, status: ParticipantStatus): Long
    fun existsByEventIdAndStatusIn(eventId: Long, statuses: Collection<ParticipantStatus>): Boolean
    fun existsByEventId(eventId: Long): Boolean

    @Query("""
        select guest.eventId as eventId, count(guest) as occupied
        from EventGuestApplication guest where guest.eventId in :eventIds and guest.status = :status
        group by guest.eventId
    """)
    fun occupancy(eventIds: Collection<Long>, status: ParticipantStatus): List<GuestOccupancy>

    @Modifying
    @Query("""
        update EventGuestApplication guest set guest.phoneHash = null, guest.phoneLastDigits = null,
            guest.name = null, guest.school = null, guest.crew = null, guest.question = null, guest.answer = null
        where guest.phoneHash is not null and guest.eventId in (
            select event.id from Event event where coalesce(event.endsAt, event.startsAt) < :cutoff
        )
    """)
    fun redactExpiredDetails(cutoff: LocalDateTime): Int

    interface GuestOccupancy {
        val eventId: Long
        val occupied: Long
    }
}
