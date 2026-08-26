package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import org.springframework.data.jpa.repository.JpaRepository

interface CoreCrewRepository : JpaRepository<CoreCrew, Long> {
    fun existsByAffiliatedSchoolAndNameIgnoreCase(affiliatedSchool: School?, name: String): Boolean

    fun existsByAffiliatedSchoolIsNullAndNameIgnoreCaseAndApprovalStatusNot(
        name: String,
        approvalStatus: CrewApprovalStatus
    ): Boolean

    fun existsByRequestedByAndApprovalStatus(requestedBy: Account, approvalStatus: CrewApprovalStatus): Boolean
    fun findAllByRequestedBy(requestedBy: Account): List<CoreCrew>
    fun findAllByStatusAndApprovalStatusOrderByNameAsc(
        status: CrewStatus,
        approvalStatus: CrewApprovalStatus
    ): List<CoreCrew>
}
