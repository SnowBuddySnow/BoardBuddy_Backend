package com.boardbuddy.boardbuddyserver.event.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "event_global_policy")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class EventGlobalPolicy {

    public static final long SINGLETON_ID = 1L;

    @Id
    private Long id;

    @Column(name = "default_group_capacity", nullable = false)
    private Integer defaultGroupCapacity;

    @Column(name = "max_group_capacity", nullable = false)
    private Integer maxGroupCapacity;

    @Column(name = "max_members_per_school_per_group", nullable = false)
    private Integer maxMembersPerSchoolPerGroup;

    @Column(name = "max_joins_per_day", nullable = false)
    private Integer maxJoinsPerDay;

    @Column(name = "max_joins_per_season", nullable = false)
    private Integer maxJoinsPerSeason;

    @Column(name = "no_show_restriction_days", nullable = false)
    private Integer noShowRestrictionDays;

    @Column(name = "late_cancel_cutoff_hours", nullable = false)
    private Integer lateCancelCutoffHours;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public static EventGlobalPolicy defaults() {
        return EventGlobalPolicy.builder()
                .id(SINGLETON_ID)
                .defaultGroupCapacity(10)
                .maxGroupCapacity(15)
                .maxMembersPerSchoolPerGroup(4)
                .maxJoinsPerDay(1)
                .maxJoinsPerSeason(3)
                .noShowRestrictionDays(14)
                .lateCancelCutoffHours(24)
                .build();
    }

    public void update(
            Integer defaultGroupCapacity,
            Integer maxGroupCapacity,
            Integer maxMembersPerSchoolPerGroup,
            Integer maxJoinsPerDay,
            Integer maxJoinsPerSeason,
            Integer noShowRestrictionDays,
            Integer lateCancelCutoffHours
    ) {
        if (defaultGroupCapacity <= 0 || maxGroupCapacity <= 0 || defaultGroupCapacity > maxGroupCapacity) {
            throw new IllegalArgumentException("Default group capacity must be positive and at most max group capacity");
        }
        if (maxMembersPerSchoolPerGroup <= 0 || maxMembersPerSchoolPerGroup > maxGroupCapacity) {
            throw new IllegalArgumentException("Max members per school must be positive and at most max group capacity");
        }
        if (maxJoinsPerDay <= 0 || maxJoinsPerSeason <= 0 || noShowRestrictionDays <= 0 || lateCancelCutoffHours < 0) {
            throw new IllegalArgumentException("Policy limits must be positive");
        }

        this.defaultGroupCapacity = defaultGroupCapacity;
        this.maxGroupCapacity = maxGroupCapacity;
        this.maxMembersPerSchoolPerGroup = maxMembersPerSchoolPerGroup;
        this.maxJoinsPerDay = maxJoinsPerDay;
        this.maxJoinsPerSeason = maxJoinsPerSeason;
        this.noShowRestrictionDays = noShowRestrictionDays;
        this.lateCancelCutoffHours = lateCancelCutoffHours;
    }
}
