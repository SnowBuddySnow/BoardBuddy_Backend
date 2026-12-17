package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.util.Optional

interface ReservationBookingRepository : JpaRepository<ReservationBooking, Long> {
    fun findAllByGuestInvitationIdOrderByReservationDayReservationDateAsc(invitationId: String): List<ReservationBooking>

    @Query("""select distinct b.participantAccount.id from ReservationBooking b, CrewMembership m
        where b.bookingCrew.id = :crewId and b.reservationDay.reservationDate = :date
        and b.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CONFIRMED
        and m.account.id = b.participantAccount.id and m.crew.id = :crewId
        and m.status = com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus.ACTIVE
        and m.account.status = com.boardbuddy.boardbuddyserver.account.domain.AccountStatus.ACTIVE
        order by b.participantAccount.id""")
    fun cleaningEligibleAccountIds(crewId: Long, date: LocalDate): List<Long>

    @Query(
        """select count(b) from ReservationBooking b where b.bookingCrew.id = :crewId
        and b.reservationDay.reservationDate = :date and b.status = :status"""
    )
    fun countForCrewOn(crewId: Long, date: LocalDate, status: ReservationStatus): Long

    @Query(
        """select count(b) from ReservationBooking b where b.bookingCrew.id = :crewId
        and b.reservationDay.reservationDate >= :fromDate
        and b.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.PENDING_APPROVAL"""
    )
    fun countPendingApprovalsFrom(crewId: Long, fromDate: LocalDate): Long

    interface PassUsage {
        val accountId: Long
        val startsOn: LocalDate
        val committed: Long
        val completed: Long
    }

    interface CompletedUsage {
        val accountId: Long
        val completed: Long
    }

    interface CalendarCount {
        val reservationDate: LocalDate
        val confirmedCount: Long
    }

    interface CrewCalendarCount {
        val reservationDate: LocalDate
        val crewId: Long
        val confirmedCount: Long
    }

    @Query(
        """select b.participantAccount.id as accountId, count(b.id) as completed from ReservationBooking b
        where b.bookingCrew.id = :crewId and b.participantAccount.id in :accountIds
        and b.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CONFIRMED
        and (b.stayCompleted = true or b.reservationDay.reservationDate < :today)
        group by b.participantAccount.id"""
    )
    fun completedByMembers(crewId: Long, accountIds: Collection<Long>, today: LocalDate): List<CompletedUsage>

    @Query(
        """select b.participantAccount.id as accountId, p.startsOn as startsOn,
        count(b.id) as committed,
        sum(case when b.stayCompleted = true or b.reservationDay.reservationDate < :today then 1 else 0 end) as completed
        from ReservationBooking b, SeasonPass p
        where p.membership.id in :membershipIds and b.participantAccount.id = p.membership.account.id
        and b.bookingCrew.id = :crewId and b.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CONFIRMED
        and b.reservationDay.reservationDate between p.startsOn and p.endsOn
        group by b.participantAccount.id, p.startsOn"""
    )
    fun summarizePassUsage(crewId: Long, membershipIds: Collection<Long>, today: LocalDate): List<PassUsage>

    @EntityGraph(attributePaths = ["reservationDay", "bookingCrew"])
    @Query(
        """select b from ReservationBooking b where b.bookingCrew.id = :crewId
        and b.participantAccount.id = :accountId order by b.reservationDay.reservationDate desc, b.id desc"""
    )
    fun findMemberStayHistory(
        crewId: Long,
        accountId: Long,
        pageable: org.springframework.data.domain.Pageable
    ): org.springframework.data.domain.Page<ReservationBooking>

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

    @EntityGraph(attributePaths = ["reservationDay", "reservationDay.seasonHouse", "bookingCrew"])
    fun findAllByParticipantAccountIdAndStatusNotInOrderByReservationDayReservationDateAsc(
        accountId: Long,
        statuses: Collection<ReservationStatus>
    ): List<ReservationBooking>

    @EntityGraph(attributePaths = ["reservationDay", "reservationDay.seasonHouse", "bookingCrew"])
    @Query(
        """
        select distinct booking from ReservationBooking booking
        where booking.participantAccount.id = :accountId
           or booking.requestedByAccount.id = :accountId
        order by booking.createdAt asc
        """
    )
    fun findAllPersonalBookings(@Param("accountId") accountId: Long): List<ReservationBooking>

    interface ReviewKeys {
        val participantId: Long?
        val crewId: Long
    }

    /** Scalar keys only, so reading them before the day lock never caches a stale booking. */
    @Query("select p.id as participantId, b.bookingCrew.id as crewId from ReservationBooking b left join b.participantAccount p where b.id = :id")
    fun findReviewKeys(@Param("id") id: Long): ReviewKeys?

    fun findAllByBookingCrewIdAndStatusNotIn(crewId: Long, statuses: Collection<ReservationStatus>): List<ReservationBooking>

    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from ReservationBooking b where b.id = :id")
    fun lockForCompletion(id: Long): Optional<ReservationBooking>

    @Query(
        """select count(b) from ReservationBooking b where b.participantAccount.id = :accountId
        and b.bookingCrew.id = :crewId and b.reservationDay.reservationDate between :fromDate and :toDate
        and b.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CONFIRMED"""
    )
    fun countPassCommitted(crewId: Long, accountId: Long, fromDate: LocalDate, toDate: LocalDate): Long

    @Query(
        """select count(b) from ReservationBooking b where b.participantAccount.id = :accountId
        and b.bookingCrew.id = :crewId and b.reservationDay.reservationDate between :fromDate and :toDate
        and b.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CONFIRMED
        and (b.stayCompleted = true or b.reservationDay.reservationDate < :today)"""
    )
    fun countPassCompleted(crewId: Long, accountId: Long, fromDate: LocalDate, toDate: LocalDate, today: LocalDate): Long

    @Query(
        """select b.reservationDay.reservationDate as reservationDate, count(b.id) as confirmedCount
        from ReservationBooking b where b.reservationDay.seasonHouse.id = :seasonHouseId
        and b.reservationDay.reservationDate >= :fromDate and b.reservationDay.reservationDate < :untilDate
        and b.status = :status group by b.reservationDay.reservationDate order by b.reservationDay.reservationDate"""
    )
    fun countCalendarBookingsBySeasonHouse(
        seasonHouseId: Long,
        fromDate: LocalDate,
        untilDate: LocalDate,
        status: ReservationStatus
    ): List<CalendarCount>

    @Query(
        """select b.reservationDay.reservationDate as reservationDate, count(b.id) as confirmedCount
        from ReservationBooking b where b.reservationDay.seasonHouse.id = :seasonHouseId
        and b.reservationDay.reservationDate >= :fromDate and b.reservationDay.reservationDate < :untilDate
        and b.guest is not null
        and b.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CONFIRMED
        group by b.reservationDay.reservationDate order by b.reservationDay.reservationDate"""
    )
    fun countConfirmedGuestsBySeasonHouse(
        seasonHouseId: Long,
        fromDate: LocalDate,
        untilDate: LocalDate
    ): List<CalendarCount>

    @Query(
        """select b.reservationDay.reservationDate as reservationDate, b.bookingCrew.id as crewId, count(b.id) as confirmedCount
        from ReservationBooking b where b.reservationDay.seasonHouse.id = :seasonHouseId
        and b.reservationDay.reservationDate >= :fromDate and b.reservationDay.reservationDate < :untilDate
        and b.status = :status group by b.reservationDay.reservationDate, b.bookingCrew.id
        order by b.reservationDay.reservationDate, b.bookingCrew.id"""
    )
    fun countCalendarBookingsBySeasonHouseAndCrew(
        seasonHouseId: Long,
        fromDate: LocalDate,
        untilDate: LocalDate,
        status: ReservationStatus
    ): List<CrewCalendarCount>

    @EntityGraph(attributePaths = ["reservationDay", "bookingCrew"])
    @Query(
        """select b from ReservationBooking b where b.reservationDay.seasonHouse.id = :seasonHouseId
        and b.reservationDay.reservationDate >= :fromDate and b.reservationDay.reservationDate < :untilDate
        and b.participantAccount.id = :accountId and b.status not in :excluded
        order by b.reservationDay.reservationDate, b.id"""
    )
    fun findOwnCalendarBookingsBySeasonHouse(
        seasonHouseId: Long,
        accountId: Long,
        fromDate: LocalDate,
        untilDate: LocalDate,
        excluded: Collection<ReservationStatus>
    ): List<ReservationBooking>

    fun countByBookingCrewIdAndParticipantAccountIdAndStatusNotIn(
        crewId: Long,
        accountId: Long,
        statuses: Collection<ReservationStatus>
    ): Long

    @Query(
        """select count(b) from ReservationBooking b
        where b.reservationDay.seasonHouse.id = :seasonHouseId
          and b.bookingCrew.id = :crewId
          and b.reservationDay.reservationDate >= :fromDate
          and b.status not in (
              com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CANCELED,
              com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.REJECTED
          )"""
    )
    fun countUpcomingActiveBookingsForHouseAndCrew(
        seasonHouseId: Long,
        crewId: Long,
        fromDate: LocalDate
    ): Long

    @Query(
        """select distinct b.reservationDay.id from ReservationBooking b
        where b.reservationDay.seasonHouse.id = :seasonHouseId
          and b.bookingCrew.id = :crewId
          and b.reservationDay.reservationDate >= :fromDate
          and b.stayCompleted = false
          and b.status not in (
              com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CANCELED,
              com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.REJECTED
          )"""
    )
    fun findUpcomingActiveDayIdsForHouseAndCrew(seasonHouseId: Long, crewId: Long, fromDate: LocalDate): List<Long>

    @Query(
        """select distinct b.reservationDay.id from ReservationBooking b
        where b.reservationDay.seasonHouse.id = :seasonHouseId
          and b.reservationDay.reservationDate >= :fromDate
          and b.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.WAITING"""
    )
    fun findUpcomingWaitingDayIds(seasonHouseId: Long, fromDate: LocalDate): List<Long>

    @EntityGraph(attributePaths = ["reservationDay", "participantAccount", "requestedByAccount"])
    @Query(
        """select b from ReservationBooking b
        where b.reservationDay.seasonHouse.id = :seasonHouseId
          and b.bookingCrew.id = :crewId
          and b.reservationDay.reservationDate >= :fromDate
          and b.status not in (
              com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CANCELED,
              com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.REJECTED
          )"""
    )
    fun findUpcomingActiveBookingsForHouseAndCrew(
        seasonHouseId: Long,
        crewId: Long,
        fromDate: LocalDate
    ): List<ReservationBooking>
}
