package com.boardbuddy.boardbuddyserver.repository.foundation;

import com.boardbuddy.boardbuddyserver.domain.foundation.ReservationGuest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ReservationGuestRepository extends JpaRepository<ReservationGuest, Long> {

    Optional<ReservationGuest> findByNameAndPhoneNumber(String name, String phoneNumber);
}
