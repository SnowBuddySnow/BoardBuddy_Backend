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
@Table(name = "membership_applications")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class MembershipApplication extends com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity {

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
    private MembershipApplicationStatus status;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "processed_by_membership_id")
    private CrewMembership processedByMembership;

    @Column(name = "processed_at")
    private LocalDateTime processedAt;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    public void approve(CrewMembership processor, LocalDateTime processedAt) {
        resolve(MembershipApplicationStatus.APPROVED, processor, processedAt);
    }

    public void reject(CrewMembership processor, LocalDateTime processedAt) {
        resolve(MembershipApplicationStatus.REJECTED, processor, processedAt);
    }

    public void cancel(LocalDateTime processedAt) {
        if (this.status != MembershipApplicationStatus.PENDING) {
            throw new IllegalStateException("Only pending applications can be canceled");
        }
        this.status = MembershipApplicationStatus.CANCELED;
        this.processedAt = processedAt;
    }

    private void resolve(
            MembershipApplicationStatus resolution,
            CrewMembership processor,
            LocalDateTime processedAt
    ) {
        if (this.status != MembershipApplicationStatus.PENDING) {
            throw new IllegalStateException("Only pending applications can be processed");
        }
        this.status = resolution;
        this.processedByMembership = processor;
        this.processedAt = processedAt;
    }

    @Override
    protected String publicCodePrefix() {
        return "MA";
    }
}
