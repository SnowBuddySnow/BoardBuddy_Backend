package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailDomain
import org.springframework.data.jpa.repository.JpaRepository

interface SchoolEmailDomainRepository : JpaRepository<SchoolEmailDomain, Long> {
    fun findAllBySchoolOrderByDomainAsc(school: School): List<SchoolEmailDomain>
    fun findAllBySchoolAndVerificationEnabledTrueOrderByDomainAsc(school: School): List<SchoolEmailDomain>
    fun deleteAllBySchool(school: School)
}
