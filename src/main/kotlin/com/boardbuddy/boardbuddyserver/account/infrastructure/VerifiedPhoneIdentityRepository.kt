package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface VerifiedPhoneIdentityRepository : JpaRepository<VerifiedPhoneIdentity, Long> {
    fun findByAccountId(accountId: Long): Optional<VerifiedPhoneIdentity>
    fun findByNormalizedPhoneNumber(normalizedPhoneNumber: String): Optional<VerifiedPhoneIdentity>
    fun deleteByAccountId(accountId: Long)
    fun findAllByAccountIdIn(accountIds: Collection<Long>): List<VerifiedPhoneIdentity>
}
