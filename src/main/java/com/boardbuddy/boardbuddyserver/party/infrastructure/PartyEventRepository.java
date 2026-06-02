package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEventStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PartyEventRepository extends JpaRepository<PartyEvent, Long> {

    @EntityGraph(attributePaths = {"createdByManager", "groups", "groups.members", "groups.members.account", "groups.members.school"})
    Optional<PartyEvent> findWithGroupsById(Long id);

    @EntityGraph(attributePaths = {"createdByManager", "groups", "groups.members", "groups.members.account", "groups.members.school"})
    List<PartyEvent> findByStatusOrderByStartsAtAsc(PartyEventStatus status);
}
