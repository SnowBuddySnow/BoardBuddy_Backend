package com.boardbuddy.boardbuddyserver.crew.infrastructure;

import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CoreCrewRepository extends JpaRepository<CoreCrew, Long> {
    boolean existsByAffiliatedSchoolAndNameIgnoreCase(School affiliatedSchool, String name);
    boolean existsByAffiliatedSchoolIsNullAndNameIgnoreCase(String name);
}
