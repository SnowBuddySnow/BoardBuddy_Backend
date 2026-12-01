package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.util.Optional

interface ReservationDayRepository : JpaRepository<ReservationDay, Long> {
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from ReservationDay d where d.seasonHouse = :house and d.reservationDate = :date")
    fun lockByHouseAndDate(@Param("house") house: SeasonHouse, @Param("date") date: LocalDate): Optional<ReservationDay>

    @Query("select b.reservationDay.id from ReservationBooking b where b.id = :bookingId")
    fun findDayIdByBookingId(@Param("bookingId") bookingId: Long): Long?

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from ReservationDay d where d.id = :dayId")
    fun lockById(@Param("dayId") dayId: Long): Optional<ReservationDay>

    @Query(
        """select d.id from ReservationDay d where d.reservationDate >= :today and d.id > :afterId
        and d.seasonHouse.active = true
        and exists (select w.id from ReservationBooking w where w.reservationDay = d and w.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.WAITING)
        and (d.seasonHouse.capacityLimited = false or (select count(c) from ReservationBooking c where c.reservationDay = d and c.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CONFIRMED) < d.seasonHouse.dailyCapacity)
        order by d.id"""
    )
    fun promotionCandidateIds(
        today: LocalDate,
        afterId: Long,
        pageable: org.springframework.data.domain.Pageable
    ): List<Long>

    @EntityGraph(attributePaths = ["seasonHouse", "bookings", "bookings.bookingCrew", "bookings.participantAccount", "bookings.guest", "bookings.requestedByAccount"])
    fun findBySeasonHouseAndReservationDate(seasonHouse: SeasonHouse, reservationDate: LocalDate): Optional<ReservationDay>

    @EntityGraph(attributePaths = ["seasonHouse", "bookings", "bookings.bookingCrew", "bookings.participantAccount", "bookings.guest", "bookings.requestedByAccount"])
    fun findBySeasonHouseAndReservationDateBetweenOrderByReservationDateAsc(
        seasonHouse: SeasonHouse,
        from: LocalDate,
        to: LocalDate
    ): List<ReservationDay>

    @EntityGraph(attributePaths = ["seasonHouse", "bookings", "bookings.bookingCrew", "bookings.participantAccount", "bookings.guest", "bookings.requestedByAccount"])
    @Query(
        """
            select d
            from ReservationDay d
            join d.bookings b
            where b.id = :bookingId
            """
    )
    fun findByBookingId(@Param("bookingId") bookingId: Long): Optional<ReservationDay>
}
