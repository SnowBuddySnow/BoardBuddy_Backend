package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolExternalIdentifier;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SchoolExternalIdentifierRepository extends JpaRepository<SchoolExternalIdentifier, Long> {
    List<SchoolExternalIdentifier> findAllBySchoolOrderByAuthorityAscExternalIdAsc(School school);
    void deleteAllBySchool(School school);
}
