package com.boardbuddy.boardbuddyserver.reservation.infrastructure;

import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.EntityGraph;
import java.time.LocalDate;
import java.util.Optional;

public interface ReservationDayRepository extends JpaRepository<ReservationDay, Long> {

    @EntityGraph(attributePaths = {"bookings"})
    Optional<ReservationDay> findByCrewAndReservationDate(CoreCrew crew, LocalDate reservationDate);
}
