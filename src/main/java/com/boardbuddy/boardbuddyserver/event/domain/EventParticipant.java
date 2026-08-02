package com.boardbuddy.boardbuddyserver.event.domain;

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
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "event_participants")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class EventParticipant extends com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private Event event;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private Account account;

    @Setter
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ParticipantStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 20)
    private PaymentStatus paymentStatus;

    @Column(name = "manager_memo", length = 1000)
    private String managerMemo;

    @Column(name = "joined_at", nullable = false)
    private LocalDateTime joinedAt;

    @Setter
    @Column(name = "cancelled_at")
    private LocalDateTime cancelledAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "consent_target_status", length = 20)
    private ParticipantStatus consentTargetStatus;

    @Column(name = "consent_due_at")
    private LocalDateTime consentDueAt;

    @Column(name = "consent_completed_at")
    private LocalDateTime consentCompletedAt;

    @Column(name = "cancellation_reason", length = 50)
    private String cancellationReason;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public void cancel() {
        this.status = ParticipantStatus.CANCELLED;
        this.cancelledAt = LocalDateTime.now();
        this.cancellationReason = "PARTICIPANT_REQUEST";
    }

    public void updateManagementDetails(PaymentStatus paymentStatus, String managerMemo) {
        this.paymentStatus = paymentStatus;
        this.managerMemo = managerMemo == null || managerMemo.isBlank() ? null : managerMemo.trim();
    }

    public void initializePaymentStatus(boolean paymentRequired) {
        if (paymentRequired && this.paymentStatus == null) {
            this.paymentStatus = PaymentStatus.UNPAID;
        }
        if (!paymentRequired) {
            this.paymentStatus = null;
        }
    }

    public void beginConsent(ParticipantStatus targetStatus, LocalDateTime dueAt) {
        if (targetStatus != ParticipantStatus.JOINED && targetStatus != ParticipantStatus.PENDING) {
            throw new IllegalArgumentException("Consent target status must be JOINED or PENDING");
        }
        this.status = ParticipantStatus.CONSENT_PENDING;
        this.consentTargetStatus = targetStatus;
        this.consentDueAt = dueAt;
        this.consentCompletedAt = null;
        this.cancelledAt = null;
        this.cancellationReason = null;
    }

    public void completeConsent(LocalDateTime completedAt) {
        if (status != ParticipantStatus.CONSENT_PENDING || consentTargetStatus == null) {
            throw new IllegalStateException("Participant is not awaiting consent");
        }
        this.status = consentTargetStatus;
        this.consentCompletedAt = completedAt;
        this.consentDueAt = null;
        this.cancelledAt = null;
        this.cancellationReason = null;
    }

    public void cancelForConsentDeadline(LocalDateTime cancelledAt) {
        this.status = ParticipantStatus.CANCELLED;
        this.cancelledAt = cancelledAt;
        this.consentDueAt = null;
        this.cancellationReason = "CONSENT_DEADLINE_EXPIRED";
    }

    @Override
    protected String publicCodePrefix() {
        return "EP";
    }
}
