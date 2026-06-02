package com.boardbuddy.boardbuddyserver.reservation.infrastructure;

import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface ReservationDayRepository extends JpaRepository<ReservationDay, Long> {

    @EntityGraph(attributePaths = {"bookings"})
    Optional<ReservationDay> findByCrewAndReservationDate(CoreCrew crew, LocalDate reservationDate);

    @EntityGraph(attributePaths = {"crew", "bookings", "bookings.participantAccount", "bookings.guest", "bookings.requestedByAccount"})
    List<ReservationDay> findByCrewAndReservationDateBetweenOrderByReservationDateAsc(
            CoreCrew crew,
            LocalDate from,
            LocalDate to
    );

    @EntityGraph(attributePaths = {"crew", "bookings", "bookings.participantAccount", "bookings.guest", "bookings.requestedByAccount"})
    @Query("""
            select d
            from ReservationDay d
            join d.bookings b
            where b.id = :bookingId
            """)
    Optional<ReservationDay> findByBookingId(@Param("bookingId") Long bookingId);
}
