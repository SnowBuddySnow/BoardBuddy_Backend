package com.boardbuddies.boardbuddiesserver.domain.foundation;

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
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "parties")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class Party {

    public static final int DEFAULT_CAPACITY = 10;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "host_account_id", nullable = false)
    private Account hostAccount;

    @Column(nullable = false, length = 100)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "starts_at", nullable = false)
    private LocalDateTime startsAt;

    @Column(name = "location_name", nullable = false, length = 200)
    private String locationName;

    @Column(nullable = false)
    @Builder.Default
    private Integer capacity = DEFAULT_CAPACITY;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private PartyStatus status = PartyStatus.OPEN;

    @Enumerated(EnumType.STRING)
    @Column(name = "join_policy", nullable = false, length = 20)
    @Builder.Default
    private PartyJoinPolicy joinPolicy = PartyJoinPolicy.OPEN_JOIN;

    @Version
    @Column(nullable = false)
    private Long version;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    @Column(name = "canceled_at")
    private LocalDateTime canceledAt;

    public boolean isOpenForDirectJoin() {
        return this.status == PartyStatus.OPEN && this.joinPolicy == PartyJoinPolicy.OPEN_JOIN;
    }

    public void markFull() {
        this.status = PartyStatus.FULL;
    }

    public void reopen() {
        if (this.status == PartyStatus.FULL) {
            this.status = PartyStatus.OPEN;
        }
    }

    public void cancel() {
        this.status = PartyStatus.CANCELED;
        this.canceledAt = LocalDateTime.now();
    }

    public boolean isHostedBy(Account account) {
        return this.hostAccount.getId().equals(account.getId());
    }

    public void touchForOptimisticLock() {
        this.updatedAt = LocalDateTime.now();
    }
}
