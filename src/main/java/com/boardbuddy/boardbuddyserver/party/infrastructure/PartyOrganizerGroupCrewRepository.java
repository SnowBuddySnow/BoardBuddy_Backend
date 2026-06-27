package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupCrew;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PartyOrganizerGroupCrewRepository extends JpaRepository<PartyOrganizerGroupCrew, Long> {
    List<PartyOrganizerGroupCrew> findByPartyOrganizerGroupId(Long groupId);
    boolean existsByPartyOrganizerGroupIdAndCrewId(Long groupId, Long crewId);
    void deleteByPartyOrganizerGroupIdAndCrewId(Long groupId, Long crewId);
}
