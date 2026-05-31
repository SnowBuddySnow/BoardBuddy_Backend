package com.boardbuddies.boardbuddiesserver.repository.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import com.boardbuddies.boardbuddiesserver.domain.foundation.CoreCrew;
import com.boardbuddies.boardbuddiesserver.domain.foundation.CrewMembership;
import com.boardbuddies.boardbuddiesserver.domain.foundation.CrewMembershipStatus;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CrewMembershipRepository extends JpaRepository<CrewMembership, Long> {

    boolean existsByAccountAndCrewAndStatus(Account account, CoreCrew crew, CrewMembershipStatus status);
}
