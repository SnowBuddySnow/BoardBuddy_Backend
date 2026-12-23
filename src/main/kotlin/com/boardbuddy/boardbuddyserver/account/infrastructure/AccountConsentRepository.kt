package com.boardbuddy.boardbuddyserver.account.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.AccountConsent
import org.springframework.data.jpa.repository.JpaRepository

interface AccountConsentRepository : JpaRepository<AccountConsent, Long> {
    fun findAllByAccountIdOrderByIdAsc(accountId: Long): List<AccountConsent>
}
