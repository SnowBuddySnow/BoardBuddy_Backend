package com.boardbuddy.boardbuddyserver.account.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.domain.SchoolAlias;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SchoolAliasRepository extends JpaRepository<SchoolAlias, Long> {
    List<SchoolAlias> findAllBySchoolOrderByAliasAsc(School school);
    List<SchoolAlias> findAllByNormalizedAliasContaining(String normalizedAlias);
    void deleteAllBySchool(School school);
}
