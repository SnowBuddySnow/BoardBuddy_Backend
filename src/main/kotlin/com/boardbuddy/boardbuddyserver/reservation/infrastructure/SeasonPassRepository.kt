package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPass
import org.springframework.data.jpa.repository.JpaRepository

interface SeasonPassRepository : JpaRepository<SeasonPass, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select p from SeasonPass p where p.id = :id")
    fun lockPass(id: Long): java.util.Optional<SeasonPass>

    fun findAllByMembershipIdOrderByStartsOnDesc(membershipId: Long): List<SeasonPass>
    fun findAllByMembershipIdInOrderByStartsOnDesc(membershipIds: Collection<Long>): List<SeasonPass>
}
