package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupRole;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface PartyOrganizerGroupMembershipRepository extends JpaRepository<PartyOrganizerGroupMembership, Long> {
    List<PartyOrganizerGroupMembership> findByAccountId(Long accountId);
    Optional<PartyOrganizerGroupMembership> findByPartyOrganizerGroupIdAndAccountId(Long groupId, Long accountId);
    List<PartyOrganizerGroupMembership> findByPartyOrganizerGroupId(Long groupId);
    boolean existsByPartyOrganizerGroupIdAndAccountId(Long groupId, Long accountId);
    boolean existsByPartyOrganizerGroupIdAndAccountIdAndRoleIn(Long groupId, Long accountId, Collection<PartyOrganizerGroupRole> roles);
    boolean existsByPartyOrganizerGroupIdAndCrewId(Long groupId, Long crewId);
}
