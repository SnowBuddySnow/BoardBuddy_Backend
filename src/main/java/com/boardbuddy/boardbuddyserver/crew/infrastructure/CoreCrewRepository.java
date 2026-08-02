package com.boardbuddy.boardbuddyserver.crew.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface CoreCrewRepository extends JpaRepository<CoreCrew, Long> {
    boolean existsByAffiliatedSchoolAndNameIgnoreCase(School affiliatedSchool, String name);

    boolean existsByAffiliatedSchoolIsNullAndNameIgnoreCaseAndApprovalStatusNot(
            String name,
            CrewApprovalStatus approvalStatus
    );
    boolean existsByRequestedByAndApprovalStatus(Account requestedBy, CrewApprovalStatus approvalStatus);
    List<CoreCrew> findAllByRequestedBy(Account requestedBy);
    List<CoreCrew> findAllByStatusAndApprovalStatusOrderByNameAsc(
            CrewStatus status,
            CrewApprovalStatus approvalStatus
    );
}
