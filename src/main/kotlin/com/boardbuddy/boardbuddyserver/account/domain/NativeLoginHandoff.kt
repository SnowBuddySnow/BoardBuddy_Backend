package com.boardbuddy.boardbuddyserver.account.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.LocalDateTime

/** A one-time code that moves a Web sign-in into the native app. Only the code's hash is stored. */
@Entity
@Table(name = "native_login_handoffs")
class NativeLoginHandoff(
    @Id
    @Column(name = "code_hash", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    var codeHash: String,

    @Column(name = "account_id", nullable = false)
    var accountId: Long,

    @Column(name = "code_challenge", nullable = false, length = 64)
    var codeChallenge: String,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: LocalDateTime,

    @Column(name = "consumed_at")
    var consumedAt: LocalDateTime? = null
)
