package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyParticipant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface PartyParticipantRepository extends JpaRepository<PartyParticipant, Long> {
    long countByPartyEventIdAndStatus(Long partyEventId, ParticipantStatus status);
    Optional<PartyParticipant> findByPartyEventIdAndAccountId(Long partyEventId, Long accountId);
    Optional<PartyParticipant> findByPartyEventIdAndAccountIdAndStatus(Long partyEventId, Long accountId, ParticipantStatus status);
    List<PartyParticipant> findByPartyEventId(Long partyEventId);
    boolean existsByPartyEventIdAndAccountIdAndStatus(Long partyEventId, Long accountId, ParticipantStatus status);
    boolean existsByPartyEventIdAndAccountIdAndStatusIn(Long partyEventId, Long accountId, Collection<ParticipantStatus> statuses);
}
