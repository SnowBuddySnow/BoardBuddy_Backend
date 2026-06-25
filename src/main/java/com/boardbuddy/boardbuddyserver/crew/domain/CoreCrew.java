package com.boardbuddy.boardbuddyserver.crew.domain;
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
public class CoreCrew {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 50)
    private String name;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "affiliated_school_id")
    private School affiliatedSchool;

    @Column(name = "is_kusbf_associated", nullable = false)
    @Builder.Default
    private Boolean kusbfAssociated = true;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private CrewStatus status = CrewStatus.ACTIVE;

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
        return Boolean.TRUE.equals(this.kusbfAssociated);
    }
}
