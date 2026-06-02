package com.boardbuddy.boardbuddyserver.reservation.domain;
import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

@Entity
@Table(
        name = "reservation_days",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_reservation_days_crew_date",
                columnNames = {"crew_id", "reservation_date"}
        )
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class ReservationDay {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "crew_id", nullable = false)
    private CoreCrew crew;

    @Column(name = "reservation_date", nullable = false)
    private LocalDate reservationDate;

    @Column(name = "capacity_limited", nullable = false)
    private Boolean capacityLimited;

    @Column(nullable = false)
    private Integer capacity;

    @OneToMany(mappedBy = "reservationDay", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<ReservationBooking> bookings = new ArrayList<>();

    @Version
    @Column(nullable = false)
    private Long version;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public void touchForOptimisticLock() {
        this.updatedAt = LocalDateTime.now();
    }

    public boolean hasBookingFor(Account participant) {
        return this.bookings.stream()
                .anyMatch(b -> b.getParticipantAccount() != null 
                        && b.getParticipantAccount().getId().equals(participant.getId())
                        && b.isActive());
    }

    public boolean hasBookingFor(ReservationGuest guest) {
        return this.bookings.stream()
                .anyMatch(b -> b.getGuest() != null 
                        && b.getGuest().getId().equals(guest.getId())
                        && b.isActive());
    }

    public ReservationBooking createBooking(Account requester, Account participant, ReservationGuest guest) {
        if (participant != null && this.hasBookingFor(participant)) {
            throw new IllegalStateException("Account already has a reservation for this day");
        }
        if (guest != null && this.hasBookingFor(guest)) {
            throw new IllegalStateException("Guest already has a reservation for this day");
        }

        ReservationBooking booking = ReservationBooking.builder()
                .reservationDay(this)
                .participantAccount(participant)
                .guest(guest)
                .requestedByAccount(requester)
                .status(ReservationStatus.WAITING)
                .teachingRequested(false)
                .build();

        if (hasConfirmableCapacity()) {
            booking.markConfirmed(LocalDateTime.now());
        } else {
            booking.markWaiting(nextWaitlistPosition(), LocalDateTime.now());
        }

        this.bookings.add(booking);
        this.touchForOptimisticLock();
        return booking;
    }

    public ReservationBooking cancelBooking(Long reservationId, Account requester) {
        ReservationBooking booking = findActiveBooking(reservationId);
        if (!booking.getRequestedByAccount().getId().equals(requester.getId())
                && (booking.getParticipantAccount() == null
                || !booking.getParticipantAccount().getId().equals(requester.getId()))) {
            throw new IllegalStateException("Only the requester or participant can cancel this reservation");
        }

        boolean wasConfirmed = booking.isConfirmed();
        booking.cancel(LocalDateTime.now());
        if (wasConfirmed) {
            promoteNextWaiting();
        }
        this.touchForOptimisticLock();
        return booking;
    }

    public long confirmedCount() {
        return this.bookings.stream()
                .filter(ReservationBooking::isConfirmed)
                .count();
    }

    public long waitingCount() {
        return this.bookings.stream()
                .filter(ReservationBooking::isWaiting)
                .count();
    }

    public Optional<ReservationBooking> nextWaitingBooking() {
        return this.bookings.stream()
                .filter(ReservationBooking::isWaiting)
                .min(Comparator
                        .comparing(ReservationBooking::getWaitlistPosition, Comparator.nullsLast(Integer::compareTo))
                        .thenComparing(ReservationBooking::getCreatedAt, Comparator.nullsLast(LocalDateTime::compareTo))
                        .thenComparing(ReservationBooking::getId, Comparator.nullsLast(Long::compareTo)));
    }

    public Optional<ReservationBooking> findBooking(Long reservationId) {
        return this.bookings.stream()
                .filter(booking -> booking.getId().equals(reservationId))
                .findFirst();
    }

    private ReservationBooking findActiveBooking(Long reservationId) {
        return findBooking(reservationId)
                .filter(ReservationBooking::isActive)
                .orElseThrow(() -> new IllegalArgumentException("Active reservation not found: " + reservationId));
    }

    private boolean hasConfirmableCapacity() {
        return !this.capacityLimited || confirmedCount() < this.capacity;
    }

    private int nextWaitlistPosition() {
        return this.bookings.stream()
                .filter(ReservationBooking::isWaiting)
                .map(ReservationBooking::getWaitlistPosition)
                .filter(position -> position != null)
                .max(Integer::compareTo)
                .orElse(0) + 1;
    }

    private void promoteNextWaiting() {
        if (!hasConfirmableCapacity()) {
            return;
        }
        nextWaitingBooking().ifPresent(booking -> booking.promote(LocalDateTime.now()));
    }
}
