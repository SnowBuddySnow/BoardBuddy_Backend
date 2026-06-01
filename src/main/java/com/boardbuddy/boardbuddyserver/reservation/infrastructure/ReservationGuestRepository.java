package com.boardbuddy.boardbuddyserver.reservation.infrastructure;

import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ReservationGuestRepository extends JpaRepository<ReservationGuest, Long> {

    Optional<ReservationGuest> findByNameAndPhoneNumber(String name, String phoneNumber);
}
