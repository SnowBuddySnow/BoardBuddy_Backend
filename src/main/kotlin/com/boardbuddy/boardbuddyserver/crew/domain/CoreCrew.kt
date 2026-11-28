package com.boardbuddy.boardbuddyserver.crew.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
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
import jakarta.persistence.OneToOne
import jakarta.persistence.Table
import jakarta.persistence.Transient
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.DynamicUpdate
import org.hibernate.annotations.UpdateTimestamp
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

@Entity
@DynamicUpdate
@Table(
    name = "crews",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uq_crews_affiliated_school_name",
            columnNames = ["affiliated_school_id", "name"]
        )
    ]
)
class CoreCrew(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @Column(nullable = false, length = 50)
    var name: String,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "affiliated_school_id")
    var affiliatedSchool: School? = null,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: CrewStatus = CrewStatus.INACTIVE,

    @Enumerated(EnumType.STRING)
    @Column(name = "approval_status", nullable = false, length = 20)
    var approvalStatus: CrewApprovalStatus = CrewApprovalStatus.APPROVED,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "requested_by_account_id")
    var requestedBy: Account? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewed_by_account_id")
    var reviewedBy: Account? = null,

    @Column(name = "reviewed_at")
    var reviewedAt: LocalDateTime? = null,

    @Column(name = "approval_note", length = 500)
    var approvalNote: String? = null,

    @Column(name = "verified_school_auto_join_enabled", nullable = false)
    var verifiedSchoolAutoJoinEnabled: Boolean = false,

    @Column(name = "invite_link_auto_join_enabled", nullable = false)
    var inviteLinkAutoJoinEnabled: Boolean = false,

    @Column(name = "crew_pin_hash", nullable = false, length = 120)
    var crewPinHash: String,

    @Column(name = "crew_pin", nullable = false, length = 4)
    var crewPin: String,

    @Column(name = "profile_image_url", length = 500)
    var profileImageUrl: String? = null,

    @OneToOne(mappedBy = "crew", cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.EAGER)
    var seasonHousePolicy: SeasonHousePolicy? = null,

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null,

    // Non-persisted constructor conveniences that initialize the 1:1 SeasonHousePolicy
    seasonHouseActive: Boolean = true,
    seasonHouseGuestEnabled: Boolean = true,
    teachingEnabled: Boolean = false,
    reservationOpenDay: DayOfWeek? = null,
    reservationOpenTime: LocalTime? = null,
    reservationOpenOffsetDays: Int? = null,
    dailyCapacity: Int = 12,
    capacityLimited: Boolean = true,
    reservationPeriodLimitDays: Int = 7
) : PublicCodeEntity() {

    init {
        if (this.seasonHousePolicy == null) {
            this.seasonHousePolicy = SeasonHousePolicy(
                crew = this,
                active = seasonHouseActive,
                dailyCapacity = dailyCapacity,
                capacityLimited = capacityLimited,
                teachingEnabled = teachingEnabled,
                openDayOfWeek = reservationOpenDay,
                openTimeKst = reservationOpenTime,
                openOffsetDays = reservationOpenOffsetDays ?: 0,
                bookingWindowDays = reservationPeriodLimitDays,
                guestEnabled = seasonHouseGuestEnabled
            )
        }
    }

    fun requirePolicy(): SeasonHousePolicy {
        val existing = this.seasonHousePolicy
        if (existing != null) return existing
        val created = SeasonHousePolicy(crew = this)
        this.seasonHousePolicy = created
        return created
    }

    @get:Transient
    var seasonHouseActive: Boolean
        get() = requirePolicy().active
        set(value) { requirePolicy().active = value }

    @get:Transient
    var seasonHouseGuestEnabled: Boolean
        get() = requirePolicy().guestEnabled
        set(value) { requirePolicy().guestEnabled = value }

    @get:Transient
    var teachingEnabled: Boolean
        get() = requirePolicy().teachingEnabled
        set(value) { requirePolicy().teachingEnabled = value }

    @get:Transient
    var reservationOpenDay: DayOfWeek?
        get() = requirePolicy().openDayOfWeek
        set(value) { requirePolicy().openDayOfWeek = value }

    @get:Transient
    var reservationOpenTime: LocalTime?
        get() = requirePolicy().openTimeKst
        set(value) { requirePolicy().openTimeKst = value }

    @get:Transient
    var reservationOpenOffsetDays: Int?
        get() {
            val p = requirePolicy()
            return if (p.openDayOfWeek == null && p.openOffsetDays == 0) null else p.openOffsetDays
        }
        set(value) { requirePolicy().openOffsetDays = value ?: 0 }

    @get:Transient
    var dailyCapacity: Int
        get() = requirePolicy().dailyCapacity
        set(value) { requirePolicy().dailyCapacity = value }

    @get:Transient
    var capacityLimited: Boolean
        get() = requirePolicy().capacityLimited
        set(value) { requirePolicy().capacityLimited = value }

    @get:Transient
    var reservationPeriodLimitDays: Int
        get() = requirePolicy().bookingWindowDays
        set(value) { requirePolicy().bookingWindowDays = value }

    @get:Transient
    var reservationWindowDays: Int?
        get() = requirePolicy().bookingWindowDays
        set(value) { if (value != null) requirePolicy().bookingWindowDays = value }

    fun isActive(): Boolean {
        return this.status == CrewStatus.ACTIVE
    }

    fun isKusbfAssociated(): Boolean {
        return this.affiliatedSchool != null
    }

    fun isSeasonHouseActive(): Boolean {
        return this.seasonHouseActive
    }

    // A.1 Option A: School email verification is never a mandatory join blocker.
    fun isSchoolVerificationRequired(): Boolean {
        return false
    }

    fun affiliateWith(school: School) {
        if (this.approvalStatus != CrewApprovalStatus.APPROVED) {
            throw IllegalStateException("Only approved crews can be affiliated with a school")
        }
        if (this.affiliatedSchool != null && this.affiliatedSchool!!.id != school.id) {
            throw IllegalStateException("Crew is already affiliated with another school")
        }
        this.affiliatedSchool = school
    }

    fun approve(reviewer: Account, reviewedAt: LocalDateTime, note: String?) {
        requirePendingApproval()
        this.approvalStatus = CrewApprovalStatus.APPROVED
        this.status = CrewStatus.ACTIVE
        this.reviewedBy = reviewer
        this.reviewedAt = reviewedAt
        this.approvalNote = blankToNull(note)
    }

    fun reject(reviewer: Account, reviewedAt: LocalDateTime, note: String?) {
        requirePendingApproval()
        this.approvalStatus = CrewApprovalStatus.REJECTED
        this.status = CrewStatus.ARCHIVED
        this.reviewedBy = reviewer
        this.reviewedAt = reviewedAt
        this.approvalNote = blankToNull(note)
    }

    fun updateSettings(
        name: String?,
        reservationOpenDay: DayOfWeek?,
        reservationOpenTime: LocalTime?,
        reservationOpenOffsetDays: Int?,
        reservationPeriodLimitDays: Int?,
        dailyCapacity: Int?,
        capacityLimited: Boolean?,
        verifiedSchoolAutoJoinEnabled: Boolean? = null
    ) {
        if (!name.isNullOrBlank()) {
            this.name = name.trim()
        }
        val policy = requirePolicy()
        if (reservationOpenDay != null) policy.openDayOfWeek = reservationOpenDay
        if (reservationOpenTime != null) policy.openTimeKst = reservationOpenTime
        if (reservationOpenOffsetDays != null) policy.openOffsetDays = reservationOpenOffsetDays
        if (reservationPeriodLimitDays != null) policy.bookingWindowDays = reservationPeriodLimitDays
        if (dailyCapacity != null) policy.dailyCapacity = dailyCapacity
        if (capacityLimited != null) policy.capacityLimited = capacityLimited
        if (verifiedSchoolAutoJoinEnabled != null) this.verifiedSchoolAutoJoinEnabled = verifiedSchoolAutoJoinEnabled
    }

    fun resetPin(crewPin: String?, crewPinHash: String?) {
        if (crewPin == null || !crewPin.matches(Regex("\\d{4}"))) {
            throw IllegalArgumentException("Crew PIN must contain exactly four digits")
        }
        if (crewPinHash.isNullOrBlank()) {
            throw IllegalArgumentException("Crew PIN hash is required")
        }
        this.crewPin = crewPin
        this.crewPinHash = crewPinHash
    }

    private fun requirePendingApproval() {
        if (this.approvalStatus != CrewApprovalStatus.PENDING) {
            throw IllegalStateException("Only pending crew requests can be reviewed")
        }
    }

    private fun blankToNull(value: String?): String? {
        return if (value.isNullOrBlank()) null else value.trim()
    }

    override fun publicCodePrefix(): String {
        return "CR"
    }
}
