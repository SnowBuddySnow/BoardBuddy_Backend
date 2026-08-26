package com.boardbuddy.boardbuddyserver.crew.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface CrewEventManagerAssignmentRepository : JpaRepository<CrewEventManagerAssignment, Long> {
    fun existsByCrewAndAccount(crew: CoreCrew, account: Account): Boolean
    fun findByCrewAndAccount(crew: CoreCrew, account: Account): Optional<CrewEventManagerAssignment>
    fun findByAccountId(accountId: Long): List<CrewEventManagerAssignment>
    fun findByAccountIdIn(accountIds: Collection<Long>): List<CrewEventManagerAssignment>
}
