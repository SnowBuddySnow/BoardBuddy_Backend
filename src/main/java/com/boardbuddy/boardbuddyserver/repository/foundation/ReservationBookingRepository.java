package com.boardbuddy.boardbuddyserver.repository.foundation;

import com.boardbuddy.boardbuddyserver.domain.foundation.Account;
import com.boardbuddy.boardbuddyserver.domain.foundation.ReservationBooking;
import com.boardbuddy.boardbuddyserver.domain.foundation.ReservationDay;
import com.boardbuddy.boardbuddyserver.domain.foundation.ReservationGuest;
import com.boardbuddy.boardbuddyserver.domain.foundation.ReservationStatus;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReservationBookingRepository extends JpaRepository<ReservationBooking, Long> {

    long countByReservationDayAndStatus(ReservationDay reservationDay, ReservationStatus status);

    boolean existsByReservationDayAndParticipantAccount(ReservationDay reservationDay, Account participantAccount);

    boolean existsByReservationDayAndGuest(ReservationDay reservationDay, ReservationGuest guest);
}
