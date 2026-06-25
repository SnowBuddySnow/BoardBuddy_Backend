package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMember;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMemberStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface PartyMemberRepository extends JpaRepository<PartyMember, Long> {

    boolean existsByEventAndAccountAndStatus(PartyEvent event, Account account, PartyMemberStatus status);

    Optional<PartyMember> findByEventAndAccountAndStatus(PartyEvent event, Account account, PartyMemberStatus status);

    @Query("""
            select count(m)
            from PartyMember m
            where m.account = :account
              and m.status = com.boardbuddy.boardbuddyserver.party.domain.PartyMemberStatus.JOINED
              and m.event.startsAt >= :from
              and m.event.startsAt < :to
            """)
    long countJoinedBetween(@Param("account") Account account, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("""
            select count(m)
            from PartyMember m
            where m.account = :account
              and m.status = com.boardbuddy.boardbuddyserver.party.domain.PartyMemberStatus.JOINED
            """)
    long countJoinedInSeason(@Param("account") Account account);
}
