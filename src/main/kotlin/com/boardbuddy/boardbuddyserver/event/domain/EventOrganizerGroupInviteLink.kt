package com.boardbuddy.boardbuddyserver.event.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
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
import jakarta.persistence.Version
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

@Entity
@Table(name = "event_organizer_group_invite_links")
class EventOrganizerGroupInviteLink(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_organizer_group_id", nullable = false)
    var eventOrganizerGroup: EventOrganizerGroup,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_account_id", nullable = false)
    var createdByAccount: Account,

    @Enumerated(EnumType.STRING)
    @Column(name = "proposed_role", nullable = false, length = 30)
    var proposedRole: EventOrganizerGroupRole,

    @Enumerated(EnumType.STRING)
    @Column(name = "eligibility_policy", nullable = false, length = 50)
    var eligibilityPolicy: OrganizerInviteEligibilityPolicy,

    @Column(name = "token_hash", nullable = false, unique = true, length = 64, updatable = false)
    var tokenHash: String,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: LocalDateTime,

    @Column(name = "max_uses")
    var maxUses: Int? = null,

    @Column(name = "used_count", nullable = false)
    var usedCount: Int = 0,

    @Column(name = "revoked_at")
    var revokedAt: LocalDateTime? = null,

    @Version
    @Column(nullable = false)
    var version: Long? = null,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    fun isExpired(now: LocalDateTime): Boolean {
        return !now.isBefore(expiresAt)
    }

    fun isExhausted(): Boolean {
        return maxUses != null && usedCount >= maxUses!!
    }

    fun isAvailable(now: LocalDateTime): Boolean {
        return revokedAt == null && !isExpired(now) && !isExhausted()
    }

    fun recordUse(now: LocalDateTime) {
        if (!isAvailable(now)) {
            throw IllegalStateException("Invitation link is no longer available")
        }
        usedCount += 1
    }

    fun revoke(now: LocalDateTime) {
        if (revokedAt == null) {
            revokedAt = now
        }
    }

    override fun publicCodePrefix(): String {
        return "OL"
    }
}
