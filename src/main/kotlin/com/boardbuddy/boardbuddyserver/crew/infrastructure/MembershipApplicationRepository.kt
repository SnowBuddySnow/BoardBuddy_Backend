package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplication
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.Optional

interface MembershipApplicationRepository : JpaRepository<MembershipApplication, Long> {
    fun countByCrewIdAndStatus(crewId: Long, status: MembershipApplicationStatus): Long

    @EntityGraph(attributePaths = ["crew"])
    fun findAllByAccountIdInOrderByCreatedAtDescIdDesc(accountIds: Collection<Long>): List<MembershipApplication>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select application from MembershipApplication application where application.id = :id and application.account = :account")
    fun findForProcessing(@Param("id") id: Long, @Param("account") account: Account): Optional<MembershipApplication>

    @Query("select application.account.id from MembershipApplication application where application.id = :id and application.crew.id = :crewId")
    fun findApplicantId(@Param("id") id: Long, @Param("crewId") crewId: Long): Long?

    fun findAllByAccountOrderByCreatedAtDesc(account: Account): List<MembershipApplication>
    fun findAllByCrewAndStatusOrderByCreatedAtAsc(
        crew: CoreCrew,
        status: MembershipApplicationStatus
    ): List<MembershipApplication>
    fun findByIdAndAccount(id: Long, account: Account): Optional<MembershipApplication>
    fun findAllByAccountAndCrewAndStatus(
        account: Account,
        crew: CoreCrew,
        status: MembershipApplicationStatus
    ): List<MembershipApplication>
    fun existsByAccountAndCrewAndStatus(
        account: Account,
        crew: CoreCrew,
        status: MembershipApplicationStatus
    ): Boolean
}
