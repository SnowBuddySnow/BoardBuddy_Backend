package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplication
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface MembershipApplicationRepository : JpaRepository<MembershipApplication, Long> {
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
