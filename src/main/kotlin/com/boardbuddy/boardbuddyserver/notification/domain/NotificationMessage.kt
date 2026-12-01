package com.boardbuddy.boardbuddyserver.notification.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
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
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.LinkedHashSet

@Entity
@Table(name = "notification_messages")
class NotificationMessage(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @Column(nullable = false, length = 60)
    var type: String,

    @Enumerated(EnumType.STRING)
    @Column(name = "sender_type", nullable = false, length = 20)
    var senderType: NotificationSenderType,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sender_account_id")
    var senderAccount: Account? = null,

    @Column(name = "context_crew_id")
    var contextCrewId: Long? = null,

    @Column(name = "context_season_house_id")
    var contextSeasonHouseId: Long? = null,

    @Column(name = "context_date")
    var contextDate: LocalDate? = null,

    @Column(nullable = false, length = 120)
    var title: String,

    @Column(nullable = false, length = 1000)
    var body: String,

    @Column(name = "action_url", length = 500)
    var actionUrl: String? = null,

    @Column(name = "published_at", nullable = false)
    var publishedAt: LocalDateTime,

    @Column(name = "expires_at")
    var expiresAt: LocalDateTime? = null,

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "notification_message_channels", joinColumns = [JoinColumn(name = "notification_id")])
    @Enumerated(EnumType.STRING)
    @Column(name = "channel", nullable = false, length = 20)
    var channels: MutableSet<NotificationChannel> = LinkedHashSet(),

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null
) : PublicCodeEntity() {

    override fun publicCodePrefix(): String {
        return "NO"
    }
}
