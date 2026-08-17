package com.boardbuddy.boardbuddyserver.crew.domain;
import com.boardbuddy.boardbuddyserver.account.domain.Account;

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
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "crew_memberships")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class CrewMembership {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "crew_id", nullable = false)
    private CoreCrew crew;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CrewRole role;

    @Column(name = "manager_access", nullable = false)
    @Builder.Default
    private boolean managerAccess = false;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private CrewMembershipStatus status;

    @Column(name = "joined_at", nullable = false)
    private LocalDateTime joinedAt;

    @Column(name = "left_at")
    private LocalDateTime leftAt;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public void changeRole(CrewRole role) {
        if (this.status != CrewMembershipStatus.ACTIVE) {
            throw new IllegalStateException("Only active memberships can change role");
        }
        this.role = role;
    }

    public void setManagerAccess(boolean managerAccess) {
        if (this.status != CrewMembershipStatus.ACTIVE) {
            throw new IllegalStateException("Only active memberships can change access");
        }
        this.managerAccess = managerAccess;
    }

    public boolean hasManagerAccess() {
        return managerAccess || role == CrewRole.CREW_MANAGER;
    }
}
