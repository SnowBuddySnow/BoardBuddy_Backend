package com.boardbuddy.boardbuddyserver.event.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

@Entity
@Table(name = "event_organizer_group_invitations")
class EventOrganizerGroupInvitation(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_organizer_group_id", nullable = false)
    var eventOrganizerGroup: EventOrganizerGroup,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invited_account_id", nullable = false)
    var invitedAccount: Account,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invited_crew_id", nullable = false)
    var invitedCrew: CoreCrew,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "invited_by_account_id", nullable = false)
    var invitedByAccount: Account,

    @Enumerated(EnumType.STRING)
    @Column(name = "proposed_role", nullable = false, length = 20)
    var proposedRole: EventOrganizerGroupRole,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: OrganizerGroupInvitationStatus = OrganizerGroupInvitationStatus.PENDING,

    @Column(name = "responded_at")
    var respondedAt: LocalDateTime? = null,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    fun accept(now: LocalDateTime) {
        requirePending()
        this.status = OrganizerGroupInvitationStatus.ACCEPTED
        this.respondedAt = now
    }

    fun decline(now: LocalDateTime) {
        requirePending()
        this.status = OrganizerGroupInvitationStatus.DECLINED
        this.respondedAt = now
    }

    fun revoke(now: LocalDateTime) {
        requirePending()
        this.status = OrganizerGroupInvitationStatus.REVOKED
        this.respondedAt = now
    }

    private fun requirePending() {
        if (this.status != OrganizerGroupInvitationStatus.PENDING) {
            throw IllegalStateException("Invitation is no longer pending")
        }
    }

    override fun publicCodePrefix(): String {
        return "OI"
    }
}
