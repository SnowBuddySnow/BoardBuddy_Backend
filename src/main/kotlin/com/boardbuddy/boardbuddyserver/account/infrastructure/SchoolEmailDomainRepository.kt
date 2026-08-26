package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailDomain
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface SchoolEmailDomainRepository : JpaRepository<SchoolEmailDomain, Long> {
    fun findAllBySchoolOrderByDomainAsc(school: School): List<SchoolEmailDomain>
    fun findAllBySchoolAndVerificationEnabledTrueOrderByDomainAsc(school: School): List<SchoolEmailDomain>
    fun findByDomain(domain: String): Optional<SchoolEmailDomain>
    fun deleteAllBySchool(school: School)
}
