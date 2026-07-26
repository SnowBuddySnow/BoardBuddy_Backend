package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import jakarta.persistence.LockModeType;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.time.LocalDateTime;

@Repository
public interface EventParticipantRepository extends JpaRepository<EventParticipant, Long> {
    long countByEventIdAndStatus(Long eventId, ParticipantStatus status);
    Optional<EventParticipant> findByEventIdAndAccountId(Long eventId, Long accountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select participant
            from EventParticipant participant
            where participant.event.id = :eventId
              and participant.account.id = :accountId
            """)
    Optional<EventParticipant> findByEventIdAndAccountIdForUpdate(
            @Param("eventId") Long eventId,
            @Param("accountId") Long accountId
    );
    Optional<EventParticipant> findByEventIdAndAccountIdAndStatus(Long eventId, Long accountId, ParticipantStatus status);
    List<EventParticipant> findByEventId(Long eventId);
    boolean existsByEventIdAndAccountIdAndStatus(Long eventId, Long accountId, ParticipantStatus status);
    boolean existsByEventIdAndAccountIdAndStatusIn(Long eventId, Long accountId, Collection<ParticipantStatus> statuses);
    boolean existsByEventId(Long eventId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select participant
            from EventParticipant participant
            where participant.status = :status
              and participant.consentDueAt <= :consentDueAt
            """)
    List<EventParticipant> findExpiredForUpdate(
            @Param("status") ParticipantStatus status,
            @Param("consentDueAt") LocalDateTime consentDueAt
    );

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
    long countCapacityOccupyingByEventId(@Param("eventId") Long eventId);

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
    long countJoinedByEventIdAndCrewId(
            @Param("eventId") Long eventId,
            @Param("crewId") Long crewId,
            @Param("participantStatus") ParticipantStatus participantStatus
    );
}
