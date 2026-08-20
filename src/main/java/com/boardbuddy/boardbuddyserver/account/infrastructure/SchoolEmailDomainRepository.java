package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailDomain;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SchoolEmailDomainRepository extends JpaRepository<SchoolEmailDomain, Long> {
    List<SchoolEmailDomain> findAllBySchoolOrderByDomainAsc(School school);
    List<SchoolEmailDomain> findAllBySchoolAndVerificationEnabledTrueOrderByDomainAsc(School school);
    Optional<SchoolEmailDomain> findByDomain(String domain);
    void deleteAllBySchool(School school);
}
