package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.event.domain.Restriction;
import com.boardbuddy.boardbuddyserver.event.domain.RestrictionStatus;
import com.boardbuddy.boardbuddyserver.event.domain.RestrictionType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;

public interface RestrictionRepository extends JpaRepository<Restriction, Long> {

    boolean existsByAccountAndTypeAndStatusAndStartsAtLessThanEqualAndEndsAtAfter(
            Account account,
            RestrictionType type,
            RestrictionStatus status,
            LocalDateTime startsAt,
            LocalDateTime endsAt
    );
}
