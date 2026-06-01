package com.boardbuddy.boardbuddyserver.repository.foundation;

import com.boardbuddy.boardbuddyserver.domain.foundation.Account;
import com.boardbuddy.boardbuddyserver.domain.foundation.CoreCrew;
import com.boardbuddy.boardbuddyserver.domain.foundation.CrewMembership;
import com.boardbuddy.boardbuddyserver.domain.foundation.CrewMembershipStatus;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CrewMembershipRepository extends JpaRepository<CrewMembership, Long> {

    boolean existsByAccountAndCrewAndStatus(Account account, CoreCrew crew, CrewMembershipStatus status);
}
