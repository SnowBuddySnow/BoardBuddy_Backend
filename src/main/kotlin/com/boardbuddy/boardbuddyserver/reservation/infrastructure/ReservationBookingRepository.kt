package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.EntityGraph
import java.time.LocalDate
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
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

    @Query(
        """
        select distinct booking from ReservationBooking booking
        where booking.participantAccount.id = :accountId
           or booking.requestedByAccount.id = :accountId
        order by booking.createdAt asc
        """
    )
    fun findAllPersonalBookings(@Param("accountId") accountId: Long): List<ReservationBooking>

    fun findAllByReservationDayCrewIdAndStatusNot(crewId: Long, status: ReservationStatus): List<ReservationBooking>
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from ReservationBooking b where b.id = :id")
    fun lockForCompletion(id: Long): Optional<ReservationBooking>

    @Query("""select count(b) from ReservationBooking b where b.participantAccount.id = :accountId
        and b.reservationDay.crew.id = :crewId and b.reservationDay.reservationDate between :fromDate and :toDate
        and b.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CONFIRMED""")
    fun countPassCommitted(crewId: Long, accountId: Long, fromDate: LocalDate, toDate: LocalDate): Long

    @Query("""select count(b) from ReservationBooking b where b.participantAccount.id = :accountId
        and b.reservationDay.crew.id = :crewId and b.reservationDay.reservationDate between :fromDate and :toDate
        and b.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CONFIRMED and b.stayCompleted = true""")
    fun countPassCompleted(crewId: Long, accountId: Long, fromDate: LocalDate, toDate: LocalDate): Long

    interface CalendarCount {
        val reservationDate: LocalDate
        val confirmedCount: Long
    }

    @Query("""select b.reservationDay.reservationDate as reservationDate, count(b.id) as confirmedCount
        from ReservationBooking b where b.reservationDay.crew.id = :crewId
        and b.reservationDay.reservationDate >= :fromDate and b.reservationDay.reservationDate < :untilDate
        and b.status = :status group by b.reservationDay.reservationDate order by b.reservationDay.reservationDate""")
    fun countCalendarBookings(crewId: Long, fromDate: LocalDate, untilDate: LocalDate, status: ReservationStatus): List<CalendarCount>

    @EntityGraph(attributePaths = ["reservationDay"])
    @Query("""select b from ReservationBooking b where b.reservationDay.crew.id = :crewId
        and b.reservationDay.reservationDate >= :fromDate and b.reservationDay.reservationDate < :untilDate
        and b.participantAccount.id = :accountId and b.status <> :excluded
        order by b.reservationDay.reservationDate, b.id""")
    fun findOwnCalendarBookings(crewId: Long, accountId: Long, fromDate: LocalDate, untilDate: LocalDate, excluded: ReservationStatus): List<ReservationBooking>

    fun countByReservationDayCrewIdAndParticipantAccountIdAndStatusNot(crewId: Long, accountId: Long, status: ReservationStatus): Long
}
