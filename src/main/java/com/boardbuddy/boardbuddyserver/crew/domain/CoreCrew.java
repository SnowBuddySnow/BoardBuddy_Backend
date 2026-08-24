package com.boardbuddy.boardbuddyserver.crew.domain;
import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.School;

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

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;

@Entity
@Table(
        name = "crews",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_crews_affiliated_school_name",
                columnNames = {"affiliated_school_id", "name"}
        )
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class CoreCrew extends com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 50)
    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "affiliated_school_id")
    private School affiliatedSchool;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private CrewStatus status = CrewStatus.INACTIVE;

    @Enumerated(EnumType.STRING)
    @Column(name = "approval_status", nullable = false, length = 20)
    @Builder.Default
    private CrewApprovalStatus approvalStatus = CrewApprovalStatus.APPROVED;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "requested_by_account_id")
    private Account requestedBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewed_by_account_id")
    private Account reviewedBy;

    @Column(name = "reviewed_at")
    private LocalDateTime reviewedAt;

    @Column(name = "approval_note", length = 500)
    private String approvalNote;

    @Column(name = "season_house_active", nullable = false)
    @Builder.Default
    private Boolean seasonHouseActive = true;

    @Column(name = "school_verification_required", nullable = false)
    @Builder.Default
    private Boolean schoolVerificationRequired = false;

    @Enumerated(EnumType.STRING)
    @Column(name = "reservation_open_day", length = 10)
    private DayOfWeek reservationOpenDay;

    @Column(name = "reservation_open_time")
    private LocalTime reservationOpenTime;

    @Column(name = "reservation_open_offset_days")
    private Integer reservationOpenOffsetDays;

    @Column(name = "daily_capacity", nullable = false)
    private Integer dailyCapacity;

    @Column(name = "capacity_limited", nullable = false)
    private Boolean capacityLimited;

    @Column(name = "reservation_period_limit_days", nullable = false)
    private Integer reservationPeriodLimitDays;

    @Column(name = "crew_pin_hash", nullable = false, length = 120)
    private String crewPinHash;

    @Column(name = "crew_pin", nullable = false, length = 4)
    private String crewPin;

    @Column(name = "profile_image_url", length = 500)
    private String profileImageUrl;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public boolean isActive() {
        return this.status == CrewStatus.ACTIVE;
    }

    public boolean isKusbfAssociated() {
        return this.affiliatedSchool != null;
    }

    public boolean isSeasonHouseActive() {
        return Boolean.TRUE.equals(this.seasonHouseActive);
    }

    public boolean isSchoolVerificationRequired() {
        return Boolean.TRUE.equals(this.schoolVerificationRequired);
    }

    public void affiliateWith(School school) {
        if (this.approvalStatus != CrewApprovalStatus.APPROVED) {
            throw new IllegalStateException("Only approved crews can be affiliated with a school");
        }
        if (this.affiliatedSchool != null && !this.affiliatedSchool.getId().equals(school.getId())) {
            throw new IllegalStateException("Crew is already affiliated with another school");
        }
        this.affiliatedSchool = school;
    }

    public void approve(Account reviewer, LocalDateTime reviewedAt, String note) {
        requirePendingApproval();
        this.approvalStatus = CrewApprovalStatus.APPROVED;
        this.status = CrewStatus.ACTIVE;
        this.reviewedBy = reviewer;
        this.reviewedAt = reviewedAt;
        this.approvalNote = blankToNull(note);
    }

    public void reject(Account reviewer, LocalDateTime reviewedAt, String note) {
        requirePendingApproval();
        this.approvalStatus = CrewApprovalStatus.REJECTED;
        this.status = CrewStatus.ARCHIVED;
        this.reviewedBy = reviewer;
        this.reviewedAt = reviewedAt;
        this.approvalNote = blankToNull(note);
    }

    public void updateSettings(
            String name,
            DayOfWeek reservationOpenDay,
            LocalTime reservationOpenTime,
            Integer reservationOpenOffsetDays,
            Integer reservationPeriodLimitDays,
            Integer dailyCapacity,
            Boolean capacityLimited,
            Boolean schoolVerificationRequired
    ) {
        if (name != null && !name.isBlank()) {
            this.name = name.trim();
        }
        if (reservationOpenDay != null) this.reservationOpenDay = reservationOpenDay;
        if (reservationOpenTime != null) this.reservationOpenTime = reservationOpenTime;
        if (reservationOpenOffsetDays != null) this.reservationOpenOffsetDays = reservationOpenOffsetDays;
        if (reservationPeriodLimitDays != null) this.reservationPeriodLimitDays = reservationPeriodLimitDays;
        if (dailyCapacity != null) this.dailyCapacity = dailyCapacity;
        if (capacityLimited != null) this.capacityLimited = capacityLimited;
        if (schoolVerificationRequired != null) this.schoolVerificationRequired = schoolVerificationRequired;
    }

    public void resetPin(String crewPin, String crewPinHash) {
        if (crewPin == null || !crewPin.matches("\\d{4}")) {
            throw new IllegalArgumentException("Crew PIN must contain exactly four digits");
        }
        if (crewPinHash == null || crewPinHash.isBlank()) {
            throw new IllegalArgumentException("Crew PIN hash is required");
        }
        this.crewPin = crewPin;
        this.crewPinHash = crewPinHash;
    }

    private void requirePendingApproval() {
        if (this.approvalStatus != CrewApprovalStatus.PENDING) {
            throw new IllegalStateException("Only pending crew requests can be reviewed");
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    protected String publicCodePrefix() {
        return "CR";
    }
}
