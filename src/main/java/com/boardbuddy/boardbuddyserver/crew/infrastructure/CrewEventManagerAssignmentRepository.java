package com.boardbuddy.boardbuddyserver.crew.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface CrewEventManagerAssignmentRepository extends JpaRepository<CrewEventManagerAssignment, Long> {
    boolean existsByCrewAndAccount(CoreCrew crew, Account account);
    Optional<CrewEventManagerAssignment> findByCrewAndAccount(CoreCrew crew, Account account);
    List<CrewEventManagerAssignment> findByAccountId(Long accountId);
    List<CrewEventManagerAssignment> findByAccount_IdIn(Collection<Long> accountIds);
}
