package com.boardbuddy.boardbuddyserver.crew.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CrewMembershipRepository extends JpaRepository<CrewMembership, Long> {

    boolean existsByAccountAndCrewAndStatus(Account account, CoreCrew crew, CrewMembershipStatus status);
}
