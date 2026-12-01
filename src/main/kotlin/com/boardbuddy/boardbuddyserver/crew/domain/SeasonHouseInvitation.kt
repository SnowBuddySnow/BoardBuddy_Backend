package com.boardbuddy.boardbuddyserver.crew.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.LocalDateTime
import java.util.UUID

@Entity
@Table(name = "season_house_invitations")
class SeasonHouseInvitation(
    @Id
    @Column(length = 36)
    var id: String = UUID.randomUUID().toString(),

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "season_house_id", nullable = false)
    var seasonHouse: SeasonHouse,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_account_id", nullable = false)
    var createdBy: Account,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_crew_id", nullable = false)
    var createdByCrew: CoreCrew,

    @Column(name = "token_hash", nullable = false, length = 64, unique = true)
    var tokenHash: String,

    @Column(name = "proposed_guaranteed_capacity", nullable = false)
    var proposedGuaranteedCapacity: Int = 0,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: LocalDateTime,

    @Column(name = "used_at")
    var usedAt: LocalDateTime? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "used_by_account_id")
    var usedByAccount: Account? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "used_by_crew_id")
    var usedByCrew: CoreCrew? = null,

    @Column(name = "revoked_at")
    var revokedAt: LocalDateTime? = null,

    @Column(name = "created_at", nullable = false)
    var createdAt: LocalDateTime = LocalDateTime.now()
)
