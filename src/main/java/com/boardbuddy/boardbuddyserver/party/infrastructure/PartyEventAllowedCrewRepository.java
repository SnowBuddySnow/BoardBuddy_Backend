package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.PartyEventAllowedCrew;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface PartyEventAllowedCrewRepository extends JpaRepository<PartyEventAllowedCrew, Long> {
    List<PartyEventAllowedCrew> findByPartyEventId(Long partyEventId);
    boolean existsByPartyEventIdAndCrewId(Long partyEventId, Long crewId);
    void deleteByPartyEventId(Long partyEventId);
}
