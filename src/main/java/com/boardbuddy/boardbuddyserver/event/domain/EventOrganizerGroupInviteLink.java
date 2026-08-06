package com.boardbuddy.boardbuddyserver.event.domain;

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
@Table(name = "event_organizer_group_invite_links")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class EventOrganizerGroupInviteLink extends com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_organizer_group_id", nullable = false)
    private EventOrganizerGroup eventOrganizerGroup;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_account_id", nullable = false)
    private Account createdByAccount;

    @Enumerated(EnumType.STRING)
    @Column(name = "proposed_role", nullable = false, length = 30)
    private EventOrganizerGroupRole proposedRole;

    @Enumerated(EnumType.STRING)
    @Column(name = "eligibility_policy", nullable = false, length = 50)
    private OrganizerInviteEligibilityPolicy eligibilityPolicy;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64, updatable = false)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "max_uses")
    private Integer maxUses;

    @Column(name = "used_count", nullable = false)
    @Builder.Default
    private Integer usedCount = 0;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @Version
    @Column(nullable = false)
    private Long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public boolean isExpired(LocalDateTime now) {
        return !now.isBefore(expiresAt);
    }

    public boolean isExhausted() {
        return maxUses != null && usedCount >= maxUses;
    }

    public boolean isAvailable(LocalDateTime now) {
        return revokedAt == null && !isExpired(now) && !isExhausted();
    }

    public void recordUse(LocalDateTime now) {
        if (!isAvailable(now)) {
            throw new IllegalStateException("Invitation link is no longer available");
        }
        usedCount += 1;
    }

    public void revoke(LocalDateTime now) {
        if (revokedAt == null) {
            revokedAt = now;
        }
    }

    @Override
    protected String publicCodePrefix() {
        return "OL";
    }
}
