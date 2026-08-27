package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.Strike
import org.springframework.data.jpa.repository.JpaRepository

interface StrikeRepository : JpaRepository<Strike, Long> {
    fun findAllByAccountIdOrderByCreatedAtAsc(accountId: Long): List<Strike>
}
