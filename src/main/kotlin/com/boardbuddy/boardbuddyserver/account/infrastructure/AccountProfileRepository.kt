package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface AccountProfileRepository : JpaRepository<AccountProfile, Long> {
    fun findByAccount(account: Account): Optional<AccountProfile>
    fun findByAccountIdIn(accountIds: Collection<Long>): List<AccountProfile>
    fun existsBySchoolIdAndStudentNumber(schoolId: Long, studentNumber: String): Boolean
}
