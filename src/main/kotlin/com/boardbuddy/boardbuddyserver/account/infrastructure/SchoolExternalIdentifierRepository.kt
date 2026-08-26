package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SchoolExternalIdentifier
import org.springframework.data.jpa.repository.JpaRepository

interface SchoolExternalIdentifierRepository : JpaRepository<SchoolExternalIdentifier, Long> {
    fun findAllBySchoolOrderByAuthorityAscExternalIdAsc(school: School): List<SchoolExternalIdentifier>
    fun deleteAllBySchool(school: School)
}
