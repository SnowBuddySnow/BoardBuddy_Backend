package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.event.domain.Event;
import com.boardbuddy.boardbuddyserver.event.domain.EventMember;
import com.boardbuddy.boardbuddyserver.event.domain.EventMemberStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface EventMemberRepository extends JpaRepository<EventMember, Long> {

    boolean existsByEventAndAccountAndStatus(Event event, Account account, EventMemberStatus status);

    Optional<EventMember> findByEventAndAccountAndStatus(Event event, Account account, EventMemberStatus status);

    @Query("""
            select count(m)
            from EventMember m
            where m.account = :account
              and m.status = com.boardbuddy.boardbuddyserver.event.domain.EventMemberStatus.JOINED
              and m.event.startsAt >= :from
              and m.event.startsAt < :to
            """)
    long countJoinedBetween(@Param("account") Account account, @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    @Query("""
            select count(m)
            from EventMember m
            where m.account = :account
              and m.status = com.boardbuddy.boardbuddyserver.event.domain.EventMemberStatus.JOINED
            """)
    long countJoinedInSeason(@Param("account") Account account);
}
