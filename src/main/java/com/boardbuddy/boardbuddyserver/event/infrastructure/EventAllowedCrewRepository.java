package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.EventAllowedCrew;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface EventAllowedCrewRepository extends JpaRepository<EventAllowedCrew, Long> {
    List<EventAllowedCrew> findByEventId(Long eventId);
    boolean existsByEventIdAndCrewId(Long eventId, Long crewId);
    void deleteByEventId(Long eventId);
}
