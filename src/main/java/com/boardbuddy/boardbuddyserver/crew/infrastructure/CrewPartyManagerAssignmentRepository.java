package com.boardbuddy.boardbuddyserver.crew.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewPartyManagerAssignment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface CrewPartyManagerAssignmentRepository extends JpaRepository<CrewPartyManagerAssignment, Long> {
    boolean existsByCrewAndAccount(CoreCrew crew, Account account);
    Optional<CrewPartyManagerAssignment> findByCrewAndAccount(CoreCrew crew, Account account);
    List<CrewPartyManagerAssignment> findByAccountId(Long accountId);
}
