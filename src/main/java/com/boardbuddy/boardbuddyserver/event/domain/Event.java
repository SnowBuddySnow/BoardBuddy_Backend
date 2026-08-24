package com.boardbuddy.boardbuddyserver.event.domain;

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
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;
import java.math.BigDecimal;

@Entity
@Table(name = "events")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class Event extends com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 100)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "activity_type", length = 50)
    private String activityType;

    @Enumerated(EnumType.STRING)
    @Column(name = "planning_mode", nullable = false, length = 30)
    @Builder.Default
    private EventPlanningMode planningMode = EventPlanningMode.MANAGER_PLANNED;

    @Column(name = "application_starts_at")
    private LocalDateTime applicationStartsAt;

    @Column(name = "starts_at", nullable = false)
    private LocalDateTime startsAt;

    @Column(name = "ends_at")
    private LocalDateTime endsAt;

    @Column(name = "location_name", length = 200)
    private String locationName;

    @Column(name = "location_address", length = 500)
    private String locationAddress;

    @Column(name = "chat_url", length = 1000)
    private String chatUrl;

    @Column(name = "chat_passcode", length = 100)
    private String chatPasscode;

    @Column(name = "chat_instructions", length = 1000)
    private String chatInstructions;

    @Column(nullable = false)
    private Integer capacity;

    @Column(name = "crew_member_limit")
    private Integer crewMemberLimit;

    @Column(name = "consent_window_minutes")
    private Integer consentWindowMinutes;

    @Column(name = "payment_required", nullable = false)
    @Builder.Default
    private Boolean paymentRequired = false;

    @Column(name = "participation_fee", precision = 12, scale = 2)
    private BigDecimal participationFee;

    @Column(name = "payment_currency", length = 3)
    private String paymentCurrency;

    @Column(name = "bank_name", length = 100)
    private String bankName;

    @Column(name = "bank_account_number", length = 100)
    private String bankAccountNumber;

    @Column(name = "bank_account_holder", length = 100)
    private String bankAccountHolder;

    @Column(name = "payment_deadline_at")
    private LocalDateTime paymentDeadlineAt;

    @Column(name = "payment_instructions", columnDefinition = "TEXT")
    private String paymentInstructions;

    @Column(name = "refund_policy", columnDefinition = "TEXT")
    private String refundPolicy;

    @Column(name = "is_kusbf_associated", nullable = false)
    @Builder.Default
    private Boolean kusbfAssociated = true;

    @Setter
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private EventStatus status = EventStatus.DRAFT;

    @Enumerated(EnumType.STRING)
    @Column(name = "visibility_type", nullable = false, length = 20)
    private VisibilityType visibilityType;

    @Enumerated(EnumType.STRING)
    @Column(name = "join_policy", nullable = false, length = 20)
    private JoinPolicy joinPolicy;

    @Column(name = "created_by_user_id", nullable = false)
    private Long createdByUserId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "organizer_group_id", nullable = false)
    private EventOrganizerGroup organizerGroup;

    @Version
    @Column(nullable = false)
    private Long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public void update(
            String title,
            String description,
            String activityType,
            EventPlanningMode planningMode,
            LocalDateTime applicationStartsAt,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            String locationName,
            String locationAddress,
            Integer capacity,
            Integer crewMemberLimit,
            Boolean kusbfAssociated,
            VisibilityType visibilityType,
            JoinPolicy joinPolicy,
            EventOrganizerGroup organizerGroup
    ) {
        this.title = title;
        this.description = description;
        this.activityType = activityType;
        this.planningMode = planningMode;
        this.applicationStartsAt = applicationStartsAt;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.locationName = locationName;
        this.locationAddress = locationAddress;
        this.capacity = capacity;
        this.crewMemberLimit = crewMemberLimit;
        this.kusbfAssociated = kusbfAssociated;
        this.visibilityType = visibilityType;
        this.joinPolicy = joinPolicy;
        this.organizerGroup = organizerGroup;
    }

    public boolean isKusbfAssociated() {
        return Boolean.TRUE.equals(this.kusbfAssociated);
    }

    public void updateChatAccess(String chatUrl, String chatPasscode, String chatInstructions) {
        this.chatUrl = chatUrl;
        this.chatPasscode = chatPasscode;
        this.chatInstructions = chatInstructions;
    }

    public void updateConsentWindowMinutes(Integer consentWindowMinutes) {
        this.consentWindowMinutes = consentWindowMinutes;
    }

    public boolean isPaymentRequired() {
        return Boolean.TRUE.equals(paymentRequired);
    }

    public void updatePaymentPolicy(
            boolean paymentRequired,
            BigDecimal participationFee,
            String paymentCurrency,
            String bankName,
            String bankAccountNumber,
            String bankAccountHolder,
            LocalDateTime paymentDeadlineAt,
            String paymentInstructions,
            String refundPolicy
    ) {
        this.paymentRequired = paymentRequired;
        this.participationFee = participationFee;
        this.paymentCurrency = paymentCurrency;
        this.bankName = bankName;
        this.bankAccountNumber = bankAccountNumber;
        this.bankAccountHolder = bankAccountHolder;
        this.paymentDeadlineAt = paymentDeadlineAt;
        this.paymentInstructions = paymentInstructions;
        this.refundPolicy = refundPolicy;
    }

    public void updateRefundPolicy(String refundPolicy) {
        this.refundPolicy = refundPolicy;
    }

    @Override
    protected String publicCodePrefix() {
        return "EV";
    }
}
