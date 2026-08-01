package com.boardbuddy.boardbuddyserver.reservation.infrastructure;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.List;

public interface ReservationBookingRepository extends JpaRepository<ReservationBooking, Long> {

    Optional<ReservationBooking> findByReservationDayAndParticipantAccountAndStatusNot(
            ReservationDay reservationDay,
            Account participantAccount,
            ReservationStatus status
    );

    Optional<ReservationBooking> findByReservationDayAndGuestAndStatusNot(
            ReservationDay reservationDay,
            ReservationGuest guest,
            ReservationStatus status
    );

    List<ReservationBooking> findAllByParticipantAccountIdAndStatusNotOrderByReservationDayReservationDateAsc(
            Long accountId,
            ReservationStatus status
    );

    List<ReservationBooking> findAllByReservationDayCrewIdAndStatusNot(Long crewId, ReservationStatus status);
}
