package com.boardbuddy.boardbuddyserver.crew.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;

public interface CrewMembershipRepository extends JpaRepository<CrewMembership, Long> {

    boolean existsByAccountAndCrewAndStatus(Account account, CoreCrew crew, CrewMembershipStatus status);

    boolean existsByAccountAndStatusAndRoleIn(
            Account account,
            CrewMembershipStatus status,
            Collection<CrewRole> roles
    );

    boolean existsByAccountAndStatusAndCrew_KusbfAssociated(
            Account account,
            CrewMembershipStatus status,
            Boolean kusbfAssociated
    );
}
