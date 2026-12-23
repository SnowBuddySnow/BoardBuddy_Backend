package com.boardbuddy.boardbuddyserver.notification.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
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
import java.time.LocalDateTime

/** A native app installation that may receive MOBILE_PUSH notifications. */
@Entity
@Table(name = "notification_devices")
class NotificationDevice(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    var account: Account,

    @Column(name = "installation_id", nullable = false, length = 64)
    var installationId: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    var platform: Platform,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    var provider: Provider,

    @Column(name = "push_token", nullable = false, length = 255)
    var pushToken: String,

    /** SHA-256 (hex) of the installation secret; the secret itself is only ever held by the app. */
    @Column(name = "secret_hash", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    var secretHash: String,

    @Column(name = "app_version", length = 20)
    var appVersion: String?,

    @Column(name = "registered_at", nullable = false)
    var registeredAt: LocalDateTime,

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    var createdAt: LocalDateTime? = null
) {
    fun reassign(account: Account, platform: Platform, provider: Provider, pushToken: String, appVersion: String?, now: LocalDateTime) {
        this.account = account
        this.platform = platform
        this.provider = provider
        this.pushToken = pushToken
        this.appVersion = appVersion
        // This timestamp also versions pending push deliveries. Advance at MySQL DATETIME(6)
        // precision even when the clock stalls or moves backwards.
        this.registeredAt = maxOf(now, this.registeredAt.plusNanos(1_000))
    }

    enum class Platform { IOS, ANDROID }

    enum class Provider(private val tokenPattern: Regex) {
        EXPO(Regex("""^Expo(nent)?PushToken\[[A-Za-z0-9_-]{1,200}]$""")),
        FCM(Regex("""^[A-Za-z0-9_:-]{20,255}$""")),
        APNS(Regex("""^[0-9a-fA-F]{64,200}$"""));

        fun accepts(token: String): Boolean = tokenPattern.matches(token)

        /** APNs device tokens are hexadecimal, so case carries no meaning; store one spelling. */
        fun normalize(token: String): String = if (this == APNS) token.lowercase() else token
    }
}
