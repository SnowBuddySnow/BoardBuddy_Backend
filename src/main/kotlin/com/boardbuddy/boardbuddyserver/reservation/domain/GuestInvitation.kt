package com.boardbuddy.boardbuddyserver.reservation.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.event.domain.Event
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.LocalDateTime
import java.util.UUID

enum class GuestInvitationTargetType {
    SEASON,
    EVENT
}

@Entity
@Table(name = "guest_invitations")
class GuestInvitation(
    @Id
    @Column(length = 36)
    var id: String = UUID.randomUUID().toString(),

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false, length = 20)
    var targetType: GuestInvitationTargetType,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "crew_id")
    var crew: CoreCrew? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "event_id")
    var event: Event? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_account_id", nullable = false)
    var createdBy: Account,

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    var tokenHash: String,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: LocalDateTime,

    @Column(name = "used_at")
    var usedAt: LocalDateTime? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "used_by_account_id")
    var usedBy: Account? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "verified_guest_id")
    var verifiedGuest: ReservationGuest? = null,

    @Column(name = "booking_token_hash", length = 64, unique = true)
    var bookingTokenHash: String? = null,

    @Column(name = "booking_token_expires_at")
    var bookingTokenExpiresAt: LocalDateTime? = null,

    /** The privacy consent the guest gave when verifying their phone; null before that and on older rows. */
    @Column(name = "privacy_version")
    var privacyVersion: Int? = null,

    @Column(name = "privacy_agreed_at")
    var privacyAgreedAt: LocalDateTime? = null,

    @Column(name = "revoked_at")
    var revokedAt: LocalDateTime? = null,

    @Column(name = "created_at", nullable = false)
    var createdAt: LocalDateTime
)
