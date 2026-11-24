package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.reservation.domain.StayCharge
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface StayChargeRepository : JpaRepository<StayCharge, Long> {
    fun findByMemberSeasonPassId(memberSeasonPassId: Long): Optional<StayCharge>
    fun findByReservationId(reservationId: Long): Optional<StayCharge>
    fun findAllByMemberSeasonPassIdIn(passIds: Collection<Long>): List<StayCharge>
    fun findAllByReservationIdIn(reservationIds: Collection<Long>): List<StayCharge>
}
