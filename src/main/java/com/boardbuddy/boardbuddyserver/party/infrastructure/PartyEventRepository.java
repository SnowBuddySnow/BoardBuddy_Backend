package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface PartyEventRepository extends JpaRepository<PartyEvent, Long> {
    List<PartyEvent> findByStatus(PartyStatus status);
    List<PartyEvent> findByOrganizerGroupId(Long organizerGroupId);
}
