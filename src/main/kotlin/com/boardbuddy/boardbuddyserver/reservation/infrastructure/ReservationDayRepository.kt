package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.LocalDate
import java.util.Optional

interface ReservationDayRepository : JpaRepository<ReservationDay, Long> {
    @org.springframework.data.jpa.repository.Query("""select d.id from ReservationDay d where d.reservationDate >= :today and d.id > :afterId
        and d.crew.seasonHousePolicy.active = true
        and exists (select w.id from ReservationBooking w where w.reservationDay = d and w.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.WAITING)
        and (d.crew.seasonHousePolicy.capacityLimited = false or (select count(c) from ReservationBooking c where c.reservationDay = d and c.status = com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus.CONFIRMED) < d.crew.seasonHousePolicy.dailyCapacity)
        order by d.id""")
    fun promotionCandidateIds(today: java.time.LocalDate, afterId: Long, pageable: org.springframework.data.domain.Pageable): List<Long>


    @EntityGraph(attributePaths = ["bookings"])
    fun findByCrewAndReservationDate(crew: CoreCrew, reservationDate: LocalDate): Optional<ReservationDay>

    @EntityGraph(attributePaths = ["crew", "bookings", "bookings.participantAccount", "bookings.guest", "bookings.requestedByAccount"])
    fun findByCrewAndReservationDateBetweenOrderByReservationDateAsc(
        crew: CoreCrew,
        from: LocalDate,
        to: LocalDate
    ): List<ReservationDay>

    @EntityGraph(attributePaths = ["crew", "bookings", "bookings.participantAccount", "bookings.guest", "bookings.requestedByAccount"])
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
