package com.boardbuddy.boardbuddyserver.party.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.party.domain.Restriction;
import com.boardbuddy.boardbuddyserver.party.domain.RestrictionStatus;
import com.boardbuddy.boardbuddyserver.party.domain.RestrictionType;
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
