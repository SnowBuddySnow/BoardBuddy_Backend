package com.boardbuddies.boardbuddiesserver.repository.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.CoreCrew;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationDay;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Optional;

public interface ReservationDayRepository extends JpaRepository<ReservationDay, Long> {

    Optional<ReservationDay> findByCrewAndReservationDate(CoreCrew crew, LocalDate reservationDate);
}
