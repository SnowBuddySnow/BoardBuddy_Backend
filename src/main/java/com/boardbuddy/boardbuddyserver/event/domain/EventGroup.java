package com.boardbuddy.boardbuddyserver.event.domain;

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
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.Set;

@Entity
@Table(
        name = "event_groups",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_event_groups_event_number",
                columnNames = {"event_id", "group_number"}
        )
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class EventGroup {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    private Event event;

    @Column(name = "group_number", nullable = false)
    private Integer groupNumber;

    @Column(nullable = false)
    private Integer capacity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private EventGroupStatus status = EventGroupStatus.OPEN;

    @OneToMany(mappedBy = "group", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private Set<EventMember> members = new LinkedHashSet<>();

    @Version
    @Column(nullable = false)
    private Long version;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public boolean canAccept(Long schoolId, int maxMembersPerSchool) {
        return this.status == EventGroupStatus.OPEN
                && joinedCount() < this.capacity
                && joinedCountBySchool(schoolId) < maxMembersPerSchool;
    }

    public EventMember addMember(Account account, School school) {
        if (this.status != EventGroupStatus.OPEN) {
            throw new IllegalStateException("Event group is not open");
        }
        if (joinedCount() >= this.capacity) {
            this.status = EventGroupStatus.FULL;
            throw new IllegalStateException("Event group is full");
        }

        EventMember member = EventMember.builder()
                .event(this.event)
                .group(this)
                .account(account)
                .school(school)
                .status(EventMemberStatus.JOINED)
                .joinedAt(LocalDateTime.now())
                .build();
        this.members.add(member);

        if (joinedCount() >= this.capacity) {
            this.status = EventGroupStatus.FULL;
        }
        touchForOptimisticLock();
        return member;
    }

    public long joinedCount() {
        return this.members.stream()
                .filter(member -> member.getStatus() == EventMemberStatus.JOINED)
                .count();
    }

    public long joinedCountBySchool(Long schoolId) {
        return this.members.stream()
                .filter(member -> member.getStatus() == EventMemberStatus.JOINED)
                .filter(member -> member.getAccount().getId() != null)
                .filter(member -> member.schoolIdEquals(schoolId))
                .count();
    }

    public void reopenIfSpace() {
        if (this.status == EventGroupStatus.FULL && joinedCount() < this.capacity) {
            this.status = EventGroupStatus.OPEN;
        }
    }

    public void close() {
        if (this.status != EventGroupStatus.CANCELED) {
            this.status = EventGroupStatus.CLOSED;
        }
    }

    public void cancel() {
        this.status = EventGroupStatus.CANCELED;
    }

    public void touchForOptimisticLock() {
        this.updatedAt = LocalDateTime.now();
    }
}
