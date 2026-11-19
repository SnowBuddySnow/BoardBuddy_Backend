package com.boardbuddy.boardbuddyserver.crew.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import jakarta.persistence.*
import java.time.LocalDateTime
import java.util.UUID

@Entity
@Table(name = "crew_invitations")
class CrewInvitation(
    @Id @Column(length = 36) var id: String = UUID.randomUUID().toString(),
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "crew_id", nullable = false) var crew: CoreCrew,
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "created_by_account_id", nullable = false) var createdBy: Account,
    @Column(name = "token_hash", nullable = false, unique = true, length = 64) var tokenHash: String,
    @Column(name = "expires_at", nullable = false) var expiresAt: LocalDateTime,
    @Column(name = "max_uses", nullable = false) var maxUses: Int,
    @Column(name = "use_count", nullable = false) var useCount: Int = 0,
    @Column(name = "revoked_at") var revokedAt: LocalDateTime? = null,
    @Column(name = "created_at", nullable = false) var createdAt: LocalDateTime
)

@Entity
@Table(name = "crew_invitation_redemptions", uniqueConstraints = [UniqueConstraint(name = "uq_crew_invitation_account", columnNames = ["invitation_id", "account_id"])])
class CrewInvitationRedemption(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long? = null,
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "invitation_id", nullable = false) var invitation: CrewInvitation,
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "account_id", nullable = false) var account: Account,
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "application_id", nullable = false) var application: MembershipApplication,
    @Column(name = "created_at", nullable = false) var createdAt: LocalDateTime
)
