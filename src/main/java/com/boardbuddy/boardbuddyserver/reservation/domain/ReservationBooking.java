package com.boardbuddy.boardbuddyserver.reservation.domain;
import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "reservations",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uq_reservations_active_day_account",
                        columnNames = {"reservation_day_id", "participant_account_id", "active_participant_key"}
                ),
                @UniqueConstraint(
                        name = "uq_reservations_active_day_guest",
                        columnNames = {"reservation_day_id", "guest_id", "active_guest_key"}
                )
        }
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class ReservationBooking extends com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reservation_day_id", nullable = false)
    private ReservationDay reservationDay;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "participant_account_id")
    private Account participantAccount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "guest_id")
    private ReservationGuest guest;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requested_by_account_id", nullable = false)
    private Account requestedByAccount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReservationStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 20)
    private PaymentStatus paymentStatus;

    @Column(name = "manager_memo", length = 1000)
    private String managerMemo;

    @Column(name = "teaching_requested", nullable = false)
    private Boolean teachingRequested;

    @Column(name = "waitlist_position")
    private Integer waitlistPosition;

    @Column(name = "confirmed_at")
    private LocalDateTime confirmedAt;

    @Column(name = "waiting_at")
    private LocalDateTime waitingAt;

    @Column(name = "promoted_at")
    private LocalDateTime promotedAt;

    @Column(name = "active_participant_key", insertable = false, updatable = false)
    private Integer activeParticipantKey;

    @Column(name = "active_guest_key", insertable = false, updatable = false)
    private Integer activeGuestKey;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "canceled_at")
    private LocalDateTime canceledAt;

    public boolean isActive() {
        return this.status != ReservationStatus.CANCELED;
    }

    public boolean isConfirmed() {
        return this.status == ReservationStatus.CONFIRMED;
    }

    public boolean isWaiting() {
        return this.status == ReservationStatus.WAITING;
    }

    public void markConfirmed(LocalDateTime now) {
        this.status = ReservationStatus.CONFIRMED;
        this.confirmedAt = now;
        this.waitingAt = null;
        this.waitlistPosition = null;
    }

    public void markWaiting(int waitlistPosition, LocalDateTime now) {
        this.status = ReservationStatus.WAITING;
        this.waitlistPosition = waitlistPosition;
        this.waitingAt = now;
    }

    public void promote(LocalDateTime now) {
        this.status = ReservationStatus.CONFIRMED;
        this.promotedAt = now;
        this.confirmedAt = now;
        this.waitlistPosition = null;
    }

    public void cancel(LocalDateTime now) {
        if (this.status == ReservationStatus.CANCELED) {
            throw new IllegalStateException("Reservation is already canceled");
        }
        this.status = ReservationStatus.CANCELED;
        this.canceledAt = now;
        this.waitlistPosition = null;
    }

    public void updateManagementDetails(PaymentStatus paymentStatus, String managerMemo) {
        this.paymentStatus = paymentStatus;
        this.managerMemo = managerMemo == null || managerMemo.isBlank() ? null : managerMemo.trim();
    }

    public void setTeachingRequested(boolean teachingRequested) {
        if (!isActive() || this.participantAccount == null) {
            throw new IllegalStateException("Teaching can only be changed for an active member reservation");
        }
        this.teachingRequested = teachingRequested;
    }

    @Override
    protected String publicCodePrefix() {
        return "RS";
    }
}
