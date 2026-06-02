package com.boardbuddy.boardbuddyserver.reservation.application;

import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay;
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

public record ReservationDayView(
        Long reservationDayId,
        Long crewId,
        LocalDate reservationDate,
        Boolean capacityLimited,
        Integer capacity,
        long confirmedCount,
        long waitingCount,
        List<ReservationBookingView> reservations
) {

    public static ReservationDayView from(ReservationDay reservationDay) {
        return new ReservationDayView(
                reservationDay.getId(),
                reservationDay.getCrew().getId(),
                reservationDay.getReservationDate(),
                reservationDay.getCapacityLimited(),
                reservationDay.getCapacity(),
                reservationDay.confirmedCount(),
                reservationDay.waitingCount(),
                reservationDay.getBookings().stream()
                        .sorted(Comparator
                                .comparing(ReservationBooking::getStatus)
                                .thenComparing(ReservationBooking::getWaitlistPosition, Comparator.nullsLast(Integer::compareTo))
                                .thenComparing(ReservationBooking::getCreatedAt, Comparator.nullsLast(java.time.LocalDateTime::compareTo))
                                .thenComparing(ReservationBooking::getId, Comparator.nullsLast(Long::compareTo)))
                        .map(ReservationBookingView::from)
                        .toList()
        );
    }

    public record ReservationBookingView(
            Long reservationId,
            Long participantAccountId,
            Long guestId,
            Long requestedByAccountId,
            ReservationStatus status,
            Integer waitlistPosition
    ) {
        static ReservationBookingView from(ReservationBooking booking) {
            return new ReservationBookingView(
                    booking.getId(),
                    booking.getParticipantAccount() == null ? null : booking.getParticipantAccount().getId(),
                    booking.getGuest() == null ? null : booking.getGuest().getId(),
                    booking.getRequestedByAccount().getId(),
                    booking.getStatus(),
                    booking.getWaitlistPosition()
            );
        }
    }
}
