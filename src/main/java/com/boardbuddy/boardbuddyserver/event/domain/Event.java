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

@Entity
@Table(name = "events")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class Event {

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
}
