package com.boardbuddy.boardbuddyserver.reservation.domain;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.account.domain.Account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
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

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import jakarta.persistence.CascadeType;
import jakarta.persistence.OneToMany;
import java.util.ArrayList;
import java.util.List;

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
                        && b.getStatus() != ReservationStatus.CANCELED);
    }

    public boolean hasBookingFor(ReservationGuest guest) {
        return this.bookings.stream()
                .anyMatch(b -> b.getGuest() != null 
                        && b.getGuest().getId().equals(guest.getId())
                        && b.getStatus() != ReservationStatus.CANCELED);
    }

    public ReservationBooking createBooking(Account requester, Account participant, ReservationGuest guest) {
        if (participant != null && this.hasBookingFor(participant)) {
            throw new IllegalStateException("Account already has a reservation for this day");
        }
        if (guest != null && this.hasBookingFor(guest)) {
            throw new IllegalStateException("Guest already has a reservation for this day");
        }

        long confirmedCount = this.bookings.stream()
                .filter(b -> b.getStatus() == ReservationStatus.CONFIRMED)
                .count();

        ReservationStatus reservationStatus = this.capacityLimited && confirmedCount >= this.capacity
                ? ReservationStatus.WAITING
                : ReservationStatus.CONFIRMED;

        ReservationBooking booking = ReservationBooking.builder()
                .reservationDay(this)
                .participantAccount(participant)
                .guest(guest)
                .requestedByAccount(requester)
                .status(reservationStatus)
                .teachingRequested(false)
                .build();

        this.bookings.add(booking);
        this.touchForOptimisticLock();
        return booking;
    }
}
