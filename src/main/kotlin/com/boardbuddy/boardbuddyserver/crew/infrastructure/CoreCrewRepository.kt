package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import jakarta.persistence.LockModeType
import java.util.Optional

interface CoreCrewRepository : JpaRepository<CoreCrew, Long> {
    @Query("""select c from CoreCrew c where lower(c.name) like lower(concat('%', :query, '%'))
        or lower(c.publicCode) = lower(:query) order by c.id asc""")
    fun searchForDeveloper(query: String, pageable: org.springframework.data.domain.Pageable): List<CoreCrew>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select crew from CoreCrew crew where crew.id = :id")
    fun findForInvitation(@Param("id") id: Long): Optional<CoreCrew>
    /** Reads only the requester id, so the crew entity is not cached before its row lock is taken. */
    @Query("select c.requestedBy.id from CoreCrew c where c.id = :id")
    fun findRequesterId(@Param("id") id: Long): Long?
    fun existsByAffiliatedSchoolAndNameIgnoreCase(affiliatedSchool: School?, name: String): Boolean

    fun existsByAffiliatedSchoolIsNullAndNameIgnoreCaseAndApprovalStatusNot(
        name: String,
        approvalStatus: CrewApprovalStatus
    ): Boolean

    fun existsByNameIgnoreCase(name: String): Boolean
    fun existsByUnmanagedTrueAndNameIgnoreCase(name: String): Boolean

    fun existsByRequestedByAndApprovalStatus(requestedBy: Account, approvalStatus: CrewApprovalStatus): Boolean
    fun findAllByRequestedBy(requestedBy: Account): List<CoreCrew>
    fun findAllByStatusAndApprovalStatusOrderByNameAsc(
        status: CrewStatus,
        approvalStatus: CrewApprovalStatus
    ): List<CoreCrew>
}
