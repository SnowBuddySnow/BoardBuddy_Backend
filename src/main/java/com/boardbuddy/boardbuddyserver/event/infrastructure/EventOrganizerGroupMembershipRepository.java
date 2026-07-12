package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface EventOrganizerGroupMembershipRepository extends JpaRepository<EventOrganizerGroupMembership, Long> {
    List<EventOrganizerGroupMembership> findByAccountId(Long accountId);
    Optional<EventOrganizerGroupMembership> findByEventOrganizerGroupIdAndAccountId(Long groupId, Long accountId);
    List<EventOrganizerGroupMembership> findByEventOrganizerGroupId(Long groupId);
    boolean existsByEventOrganizerGroupIdAndAccountId(Long groupId, Long accountId);
    boolean existsByEventOrganizerGroupIdAndAccountIdAndRoleIn(Long groupId, Long accountId, Collection<EventOrganizerGroupRole> roles);
    boolean existsByEventOrganizerGroupIdAndCrewId(Long groupId, Long crewId);
}
