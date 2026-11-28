package com.boardbuddy.boardbuddyserver.event.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import java.time.LocalDateTime

@Entity
@Table(name = "non_member_conversion_tokens")
class NonMemberConversionToken(
    @Id
    @Column(name = "token_hash", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    var tokenHash: String,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "non_member_id", nullable = false)
    var nonMember: NonMemberProfile,

    @Column(name = "normalized_phone_number", nullable = false, length = 20)
    var normalizedPhoneNumber: String,

    @Column(name = "created_at", nullable = false)
    var createdAt: LocalDateTime,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: LocalDateTime,

    @Column(name = "consumed_at")
    var consumedAt: LocalDateTime? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "consumed_by_account_id")
    var consumedByAccount: Account? = null
)
