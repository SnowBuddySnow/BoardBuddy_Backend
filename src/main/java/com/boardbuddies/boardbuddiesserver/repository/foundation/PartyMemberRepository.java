package com.boardbuddies.boardbuddiesserver.repository.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import com.boardbuddies.boardbuddiesserver.domain.foundation.Party;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyMember;
import com.boardbuddies.boardbuddiesserver.domain.foundation.PartyMemberStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PartyMemberRepository extends JpaRepository<PartyMember, Long> {

    long countByPartyAndStatus(Party party, PartyMemberStatus status);

    long countByPartyIdAndStatus(Long partyId, PartyMemberStatus status);

    boolean existsByPartyAndAccountAndStatus(Party party, Account account, PartyMemberStatus status);

    Optional<PartyMember> findByPartyAndAccountAndStatus(Party party, Account account, PartyMemberStatus status);

    List<PartyMember> findByPartyAndStatusOrderByJoinedAtAsc(Party party, PartyMemberStatus status);
}
