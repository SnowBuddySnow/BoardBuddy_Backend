package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupCrew;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EventOrganizerGroupCrewRepository extends JpaRepository<EventOrganizerGroupCrew, Long> {
    List<EventOrganizerGroupCrew> findByEventOrganizerGroupId(Long groupId);
    boolean existsByEventOrganizerGroupIdAndCrewId(Long groupId, Long crewId);
    void deleteByEventOrganizerGroupIdAndCrewId(Long groupId, Long crewId);
}
