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
        name = "party_groups",
        uniqueConstraints = @UniqueConstraint(
                name = "uq_party_groups_event_number",
                columnNames = {"party_event_id", "group_number"}
        )
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class PartyGroup {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "party_event_id", nullable = false)
    private PartyEvent event;

    @Column(name = "group_number", nullable = false)
    private Integer groupNumber;

    @Column(nullable = false)
    private Integer capacity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private PartyGroupStatus status = PartyGroupStatus.OPEN;

    @OneToMany(mappedBy = "group", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private Set<PartyMember> members = new LinkedHashSet<>();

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
        return this.status == PartyGroupStatus.OPEN
                && joinedCount() < this.capacity
                && joinedCountBySchool(schoolId) < maxMembersPerSchool;
    }

    public PartyMember addMember(Account account, School school) {
        if (this.status != PartyGroupStatus.OPEN) {
            throw new IllegalStateException("Party group is not open");
        }
        if (joinedCount() >= this.capacity) {
            this.status = PartyGroupStatus.FULL;
            throw new IllegalStateException("Party group is full");
        }

        PartyMember member = PartyMember.builder()
                .event(this.event)
                .group(this)
                .account(account)
                .school(school)
                .status(PartyMemberStatus.JOINED)
                .joinedAt(LocalDateTime.now())
                .build();
        this.members.add(member);

        if (joinedCount() >= this.capacity) {
            this.status = PartyGroupStatus.FULL;
        }
        touchForOptimisticLock();
        return member;
    }

    public long joinedCount() {
        return this.members.stream()
                .filter(member -> member.getStatus() == PartyMemberStatus.JOINED)
                .count();
    }

    public long joinedCountBySchool(Long schoolId) {
        return this.members.stream()
                .filter(member -> member.getStatus() == PartyMemberStatus.JOINED)
                .filter(member -> member.getAccount().getId() != null)
                .filter(member -> member.schoolIdEquals(schoolId))
                .count();
    }

    public void reopenIfSpace() {
        if (this.status == PartyGroupStatus.FULL && joinedCount() < this.capacity) {
            this.status = PartyGroupStatus.OPEN;
        }
    }

    public void close() {
        if (this.status != PartyGroupStatus.CANCELED) {
            this.status = PartyGroupStatus.CLOSED;
        }
    }

    public void cancel() {
        this.status = PartyGroupStatus.CANCELED;
    }

    public void touchForOptimisticLock() {
        this.updatedAt = LocalDateTime.now();
    }
}
