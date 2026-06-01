package com.boardbuddy.boardbuddyserver.repository.foundation;

import com.boardbuddy.boardbuddyserver.domain.foundation.Account;
import com.boardbuddy.boardbuddyserver.domain.foundation.Party;
import com.boardbuddy.boardbuddyserver.domain.foundation.PartyMember;
import com.boardbuddy.boardbuddyserver.domain.foundation.PartyMemberStatus;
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
