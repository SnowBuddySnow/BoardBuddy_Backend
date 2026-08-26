package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface ReservationBookingRepository : JpaRepository<ReservationBooking, Long> {

    fun findByReservationDayAndParticipantAccountAndStatusNot(
        reservationDay: ReservationDay,
        participantAccount: Account,
        status: ReservationStatus
    ): Optional<ReservationBooking>

    fun findByReservationDayAndGuestAndStatusNot(
        reservationDay: ReservationDay,
        guest: ReservationGuest,
        status: ReservationStatus
    ): Optional<ReservationBooking>

    fun findAllByParticipantAccountIdAndStatusNotOrderByReservationDayReservationDateAsc(
        accountId: Long,
        status: ReservationStatus
    ): List<ReservationBooking>

    fun findAllByReservationDayCrewIdAndStatusNot(crewId: Long, status: ReservationStatus): List<ReservationBooking>
}
