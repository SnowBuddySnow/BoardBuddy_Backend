package com.boardbuddy.boardbuddyserver.crew.domain

import jakarta.persistence.CascadeType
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
@Table(name = "season_house_crews")
class SeasonHouseCrew(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.EAGER, optional = false, cascade = [CascadeType.PERSIST, CascadeType.MERGE])
    @JoinColumn(name = "season_house_id", nullable = false)
    var seasonHouse: SeasonHouse,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "crew_id", nullable = false)
    var crew: CoreCrew,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var role: SeasonHouseCrewRole = SeasonHouseCrewRole.CO_HOST,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: SeasonHouseCrewStatus = SeasonHouseCrewStatus.ACTIVE,

    @Column(name = "guaranteed_capacity", nullable = false)
    var guaranteedCapacity: Int = 0,

    @Column(name = "display_label", length = 12)
    var displayLabel: String? = null,

    @Enumerated(EnumType.STRING)
    @Column(name = "badge_color", nullable = false, length = 20)
    var badgeColor: SeasonHouseBadgeColor = SeasonHouseBadgeColor.BLUE,

    @Column(name = "teaching_enabled", nullable = false)
    var teachingEnabled: Boolean = false,

    @Column(name = "guest_enabled", nullable = false)
    var guestEnabled: Boolean = true,

    @Enumerated(EnumType.STRING)
    @Column(name = "guest_approval_mode", nullable = false, length = 32)
    var guestApprovalMode: GuestApprovalMode = GuestApprovalMode.INVITE_REQUIRED,

    @Column(name = "guest_per_night_fee_krw", nullable = false)
    var guestPerNightFeeKrw: Int = 0,

    @Column(name = "payg_per_night_fee_krw", nullable = false)
    var paygPerNightFeeKrw: Int = 0,

    @Column(name = "joined_at", nullable = false)
    var joinedAt: LocalDateTime = LocalDateTime.now(),

    @Column(name = "left_at")
    var leftAt: LocalDateTime? = null,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null,

    @Column(name = "active_crew_key", insertable = false, updatable = false)
    var activeCrewKey: Byte? = null
) {
    fun isActive(): Boolean = status == SeasonHouseCrewStatus.ACTIVE

    fun effectiveDisplayLabel(): String {
        val custom = displayLabel?.trim()
        if (!custom.isNullOrEmpty()) return custom
        val raw = crew.name.trim()
        return if (raw.length <= 6) raw else raw.take(4)
    }

    fun leave(now: LocalDateTime) {
        status = SeasonHouseCrewStatus.LEFT
        leftAt = now
    }

    fun remove(now: LocalDateTime) {
        status = SeasonHouseCrewStatus.REMOVED
        leftAt = now
    }
}
