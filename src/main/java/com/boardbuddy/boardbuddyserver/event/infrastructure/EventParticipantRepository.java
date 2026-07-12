package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface EventParticipantRepository extends JpaRepository<EventParticipant, Long> {
    long countByEventIdAndStatus(Long eventId, ParticipantStatus status);
    Optional<EventParticipant> findByEventIdAndAccountId(Long eventId, Long accountId);
    Optional<EventParticipant> findByEventIdAndAccountIdAndStatus(Long eventId, Long accountId, ParticipantStatus status);
    List<EventParticipant> findByEventId(Long eventId);
    boolean existsByEventIdAndAccountIdAndStatus(Long eventId, Long accountId, ParticipantStatus status);
    boolean existsByEventIdAndAccountIdAndStatusIn(Long eventId, Long accountId, Collection<ParticipantStatus> statuses);

    @Query("""
            select count(participant)
            from EventParticipant participant
            join CrewMembership membership on membership.account = participant.account
            where participant.event.id = :eventId
              and participant.status = :participantStatus
              and membership.crew.id = :crewId
              and membership.status = com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus.ACTIVE
            """)
    long countJoinedByEventIdAndCrewId(
            @Param("eventId") Long eventId,
            @Param("crewId") Long crewId,
            @Param("participantStatus") ParticipantStatus participantStatus
    );
}
