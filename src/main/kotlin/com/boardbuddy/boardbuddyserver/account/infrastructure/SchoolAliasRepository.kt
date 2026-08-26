package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SchoolAlias
import org.springframework.data.jpa.repository.JpaRepository

interface SchoolAliasRepository : JpaRepository<SchoolAlias, Long> {
    fun findAllBySchoolOrderByAliasAsc(school: School): List<SchoolAlias>
    fun findAllByNormalizedAliasContaining(normalizedAlias: String): List<SchoolAlias>
    fun deleteAllBySchool(school: School)
}
