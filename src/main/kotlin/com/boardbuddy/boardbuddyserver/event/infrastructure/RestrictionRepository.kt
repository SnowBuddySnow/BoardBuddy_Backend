package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.event.domain.Restriction
import com.boardbuddy.boardbuddyserver.event.domain.RestrictionStatus
import com.boardbuddy.boardbuddyserver.event.domain.RestrictionType
import org.springframework.data.jpa.repository.JpaRepository
import java.time.LocalDateTime

interface RestrictionRepository : JpaRepository<Restriction, Long> {
    fun findAllByAccountIdOrderByCreatedAtAsc(accountId: Long): List<Restriction>

    fun existsByAccountAndTypeAndStatusAndStartsAtLessThanEqualAndEndsAtAfter(
        account: Account,
        type: RestrictionType,
        status: RestrictionStatus,
        startsAt: LocalDateTime,
        endsAt: LocalDateTime
    ): Boolean
}
