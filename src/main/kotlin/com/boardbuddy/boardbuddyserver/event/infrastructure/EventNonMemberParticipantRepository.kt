package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventNonMemberParticipant
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.util.Optional

@Repository
interface EventNonMemberParticipantRepository : JpaRepository<EventNonMemberParticipant, Long> {
    interface Occupancy {
        val eventId: Long
        val occupied: Long
    }

    @EntityGraph(attributePaths = ["nonMember", "nonMember.affiliatedSchool", "event", "event.hostCrew"])
    fun findByPublicCode(publicCode: String): Optional<EventNonMemberParticipant>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from EventNonMemberParticipant p where p.event.id = :eventId and p.publicCode = :publicCode")
    fun findByEventIdAndPublicCodeForUpdate(
        @Param("eventId") eventId: Long,
        @Param("publicCode") publicCode: String
    ): Optional<EventNonMemberParticipant>

    @EntityGraph(attributePaths = ["nonMember", "nonMember.affiliatedSchool"])
    fun findByEventIdAndNonMemberId(eventId: Long, nonMemberId: Long): Optional<EventNonMemberParticipant>

    @EntityGraph(attributePaths = ["nonMember", "nonMember.affiliatedSchool"])
    fun findByEventIdAndConvertedParticipantIsNullOrderByJoinedAtAsc(eventId: Long): List<EventNonMemberParticipant>

    @EntityGraph(attributePaths = ["event", "nonMember"])
    fun findByNonMemberIdAndConvertedParticipantIsNullOrderByJoinedAtAsc(nonMemberId: Long): List<EventNonMemberParticipant>

    fun countByEventIdAndStatusAndConvertedParticipantIsNull(eventId: Long, status: ParticipantStatus): Long

    fun existsByEventId(eventId: Long): Boolean

    fun existsByEventIdAndNonMemberNormalizedPhoneNumberAndStatusInAndConvertedParticipantIsNull(
        eventId: Long,
        normalizedPhoneNumber: String,
        statuses: Collection<ParticipantStatus>
    ): Boolean

    @Query("""
        select p.event.id as eventId, count(p.id) as occupied
        from EventNonMemberParticipant p
        where p.event.id in :eventIds
          and p.status = :status
          and p.convertedParticipant is null
        group by p.event.id
    """)
    fun occupancy(
        @Param("eventIds") eventIds: Collection<Long>,
        @Param("status") status: ParticipantStatus
    ): List<Occupancy>
}
