package com.boardbuddies.boardbuddiesserver.repository.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationGuest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ReservationGuestRepository extends JpaRepository<ReservationGuest, Long> {

    Optional<ReservationGuest> findByNameAndPhoneNumber(String name, String phoneNumber);
}
