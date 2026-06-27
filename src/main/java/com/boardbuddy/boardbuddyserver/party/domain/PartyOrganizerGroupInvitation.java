package com.boardbuddy.boardbuddyserver.party.domain;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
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
@Table(name = "party_organizer_group_invitations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class PartyOrganizerGroupInvitation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "party_organizer_group_id", nullable = false)
    private PartyOrganizerGroup partyOrganizerGroup;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invited_account_id", nullable = false)
    private Account invitedAccount;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invited_crew_id", nullable = false)
    private CoreCrew invitedCrew;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invited_by_account_id", nullable = false)
    private Account invitedByAccount;

    @Enumerated(EnumType.STRING)
    @Column(name = "proposed_role", nullable = false, length = 20)
    private PartyOrganizerGroupRole proposedRole;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private OrganizerGroupInvitationStatus status = OrganizerGroupInvitationStatus.PENDING;

    @Column(name = "responded_at")
    private LocalDateTime respondedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    public void accept(LocalDateTime now) {
        requirePending();
        this.status = OrganizerGroupInvitationStatus.ACCEPTED;
        this.respondedAt = now;
    }

    public void decline(LocalDateTime now) {
        requirePending();
        this.status = OrganizerGroupInvitationStatus.DECLINED;
        this.respondedAt = now;
    }

    public void revoke(LocalDateTime now) {
        requirePending();
        this.status = OrganizerGroupInvitationStatus.REVOKED;
        this.respondedAt = now;
    }

    private void requirePending() {
        if (this.status != OrganizerGroupInvitationStatus.PENDING) {
            throw new IllegalStateException("Invitation is no longer pending");
        }
    }
}
