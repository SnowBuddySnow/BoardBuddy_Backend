package com.boardbuddies.boardbuddiesserver.repository.foundation;

import com.boardbuddies.boardbuddiesserver.domain.foundation.Account;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationBooking;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationDay;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationGuest;
import com.boardbuddies.boardbuddiesserver.domain.foundation.ReservationStatus;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReservationBookingRepository extends JpaRepository<ReservationBooking, Long> {

    long countByReservationDayAndStatus(ReservationDay reservationDay, ReservationStatus status);

    boolean existsByReservationDayAndParticipantAccount(ReservationDay reservationDay, Account participantAccount);

    boolean existsByReservationDayAndGuest(ReservationDay reservationDay, ReservationGuest guest);
}
