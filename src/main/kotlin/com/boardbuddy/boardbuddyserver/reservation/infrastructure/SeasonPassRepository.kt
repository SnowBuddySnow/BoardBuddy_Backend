package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPass
import org.springframework.data.jpa.repository.JpaRepository

interface SeasonPassRepository : JpaRepository<SeasonPass, Long> {
    fun findAllByMembershipIdOrderByStartsOnDesc(membershipId: Long): List<SeasonPass>
    fun findAllByMembershipIdInOrderByStartsOnDesc(membershipIds: Collection<Long>): List<SeasonPass>
}
