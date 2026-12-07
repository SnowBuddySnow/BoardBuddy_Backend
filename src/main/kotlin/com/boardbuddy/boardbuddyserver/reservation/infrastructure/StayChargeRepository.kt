package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.reservation.domain.StayCharge
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.util.Optional

interface StayChargeRepository : JpaRepository<StayCharge, Long> {
    fun findByMemberSeasonPassId(memberSeasonPassId: Long): Optional<StayCharge>
    fun findByReservationId(reservationId: Long): Optional<StayCharge>
    fun findAllByMemberSeasonPassIdIn(passIds: Collection<Long>): List<StayCharge>
    fun findAllByReservationIdIn(reservationIds: Collection<Long>): List<StayCharge>

    /** Unpaid stay fees of a crew's active bookings. A charge without an amount is nothing to collect. */
    @Query(
        """select count(c) from StayCharge c where c.reservation.bookingCrew.id = :crewId
        and c.paymentStatus = com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus.UNPAID and c.amountKrw > 0
        and c.reservation.status not in (
            com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CANCELED,
            com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.REJECTED)
        and (:accountId is null or c.reservation.participantAccount.id = :accountId)"""
    )
    fun countUnpaidStayCharges(crewId: Long, accountId: Long?): Long

    /** Unpaid pass fees of a crew's active members. */
    @Query(
        """select count(c) from StayCharge c where c.memberSeasonPass.membership.crew.id = :crewId
        and c.memberSeasonPass.membership.status = com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus.ACTIVE
        and c.paymentStatus = com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus.UNPAID and c.amountKrw > 0
        and (:accountId is null or c.memberSeasonPass.membership.account.id = :accountId)"""
    )
    fun countUnpaidPassCharges(crewId: Long, accountId: Long?): Long
}
