package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.party.domain.Party;
import com.boardbuddy.boardbuddyserver.party.domain.PartyStatus;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PartyRepository extends JpaRepository<Party, Long> {

    @EntityGraph(attributePaths = "hostAccount")
    List<Party> findByStatusOrderByStartsAtAsc(PartyStatus status);

    @EntityGraph(attributePaths = "hostAccount")
    Optional<Party> findWithHostAccountById(Long id);

    @EntityGraph(attributePaths = {"hostAccount", "members"})
    @Query("select p from Party p where p.id = :id")
    Optional<Party> findWithMembersAndHostById(@Param("id") Long id);

    @Query("select count(m) from Party p join p.members m where p.id = :partyId and m.status = com.boardbuddy.boardbuddyserver.party.domain.PartyMemberStatus.JOINED")
    long countJoinedMembers(@Param("partyId") Long partyId);
}
