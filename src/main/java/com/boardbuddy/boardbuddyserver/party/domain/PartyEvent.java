package com.boardbuddy.boardbuddyserver.party.domain;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.School;
import jakarta.persistence.CascadeType;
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
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.Set;

@Entity
@Table(name = "party_events")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class PartyEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_manager_account_id", nullable = false)
    private Account createdByManager;

    @Column(nullable = false, length = 100)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "starts_at", nullable = false)
    private LocalDateTime startsAt;

    @Column(name = "location_name", nullable = false, length = 200)
    private String locationName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private PartyEventStatus status = PartyEventStatus.DRAFT;

    @Column(name = "group_capacity", nullable = false)
    private Integer groupCapacity;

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

    @OneToMany(mappedBy = "event", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private Set<PartyGroup> groups = new LinkedHashSet<>();

    @Version
    @Column(nullable = false)
    private Long version;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "opened_at")
    private LocalDateTime openedAt;

    @Column(name = "canceled_at")
    private LocalDateTime canceledAt;

    @Column(name = "completed_at")
    private LocalDateTime completedAt;

    public void open() {
        if (this.status != PartyEventStatus.DRAFT) {
            throw new IllegalStateException("Only draft events can be opened");
        }
        this.status = PartyEventStatus.OPEN;
        this.openedAt = LocalDateTime.now();
        ensureAtLeastOneGroup();
    }

    public void cancel() {
        if (this.status == PartyEventStatus.COMPLETED) {
            throw new IllegalStateException("Completed event cannot be canceled");
        }
        this.status = PartyEventStatus.CANCELED;
        this.canceledAt = LocalDateTime.now();
        this.groups.forEach(PartyGroup::cancel);
    }

    public void complete() {
        if (this.status == PartyEventStatus.CANCELED) {
            throw new IllegalStateException("Canceled event cannot be completed");
        }
        this.status = PartyEventStatus.COMPLETED;
        this.completedAt = LocalDateTime.now();
        this.groups.forEach(PartyGroup::close);
    }

    public boolean isOpenForJoin() {
        return this.status == PartyEventStatus.OPEN;
    }

    public PartyMember assignToGroup(Account account, School school) {
        if (!isOpenForJoin()) {
            throw new IllegalStateException("Party event is not open");
        }
        if (hasActiveMember(account)) {
            throw new IllegalStateException("Account already has an active membership for this event");
        }

        PartyGroup group = this.groups.stream()
                .filter(groupCandidate -> groupCandidate.canAccept(school.getId(), this.maxMembersPerSchoolPerGroup))
                .min(Comparator.comparing(PartyGroup::getGroupNumber))
                .orElseGet(this::createNextGroup);

        PartyMember member = group.addMember(account, school);
        touchForOptimisticLock();
        return member;
    }

    public void leave(Account account) {
        PartyMember member = findActiveMember(account);
        member.leave();
        member.getGroup().reopenIfSpace();
        touchForOptimisticLock();
    }

    public PartyMember findActiveMember(Account account) {
        return this.groups.stream()
                .flatMap(group -> group.getMembers().stream())
                .filter(member -> member.isActiveFor(account))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Account is not an active party member"));
    }

    public boolean hasActiveMember(Account account) {
        return this.groups.stream()
                .flatMap(group -> group.getMembers().stream())
                .anyMatch(member -> member.isActiveFor(account));
    }

    public boolean managerCanView(Account account) {
        return this.createdByManager.getId().equals(account.getId());
    }

    public long joinedCount() {
        return this.groups.stream().mapToLong(PartyGroup::joinedCount).sum();
    }

    public void ensureAtLeastOneGroup() {
        if (this.groups.isEmpty()) {
            createNextGroup();
        }
    }

    public PartyGroup createNextGroup() {
        int nextNumber = this.groups.stream()
                .map(PartyGroup::getGroupNumber)
                .max(Integer::compareTo)
                .orElse(0) + 1;
        PartyGroup group = PartyGroup.builder()
                .event(this)
                .groupNumber(nextNumber)
                .capacity(this.groupCapacity)
                .status(PartyGroupStatus.OPEN)
                .build();
        this.groups.add(group);
        return group;
    }

    public void touchForOptimisticLock() {
        this.updatedAt = LocalDateTime.now();
    }
}
