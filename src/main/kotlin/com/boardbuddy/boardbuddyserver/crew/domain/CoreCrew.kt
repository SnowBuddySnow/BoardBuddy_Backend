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
import jakarta.persistence.OneToMany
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

    /** 무조건 승인 모드: every join request, from an invitation or from crew search, joins at once. */
    @Column(name = "invite_link_auto_join_enabled", nullable = false)
    var inviteLinkAutoJoinEnabled: Boolean = false,

    /** Only pre-registered crews use instant member admission until a developer assigns the captain. */
    @Column(nullable = false)
    var unmanaged: Boolean = false,

    /** 가입 신청 불가: crew search cannot request to join; invitation links still work. */
    @Column(name = "join_requests_closed", nullable = false)
    var joinRequestsClosed: Boolean = false,

    @Column(name = "crew_pin_hash", nullable = false, length = 120)
    var crewPinHash: String,

    @Column(name = "crew_pin", nullable = false, length = 4)
    var crewPin: String,

    @Column(name = "profile_image_url", length = 500)
    var profileImageUrl: String? = null,

    @OneToMany(mappedBy = "crew", cascade = [CascadeType.PERSIST, CascadeType.MERGE], fetch = FetchType.EAGER)
    var seasonHouseCrews: MutableList<SeasonHouseCrew> = ArrayList(),

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null,

    // Convenience constructor parameters that initialize a default standalone SeasonHouse link.
    createDefaultSeasonHouse: Boolean = true,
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
        if (createDefaultSeasonHouse && this.seasonHouseCrews.isEmpty()) {
            val house = SeasonHouse(
                name = "${name.trim()} 시즌방".take(80),
                active = seasonHouseActive,
                dailyCapacity = dailyCapacity,
                capacityLimited = capacityLimited,
                openDayOfWeek = reservationOpenDay,
                openTimeKst = reservationOpenTime,
                openOffsetDays = reservationOpenOffsetDays ?: 0,
                bookingWindowDays = reservationPeriodLimitDays
            )
            this.seasonHouseCrews.add(
                SeasonHouseCrew(
                    seasonHouse = house,
                    crew = this,
                    role = SeasonHouseCrewRole.OWNER,
                    status = SeasonHouseCrewStatus.ACTIVE,
                    guaranteedCapacity = 0,
                    badgeColor = SeasonHouseBadgeColor.BLUE,
                    teachingEnabled = teachingEnabled,
                    guestEnabled = seasonHouseGuestEnabled
                )
            )
        }
    }

    fun activeSeasonHouseLink(): SeasonHouseCrew? {
        return this.seasonHouseCrews.firstOrNull { it.isActive() }
    }

    fun requireActiveSeasonHouseLink(): SeasonHouseCrew {
        val existing = activeSeasonHouseLink()
        if (existing != null) return existing
        val house = SeasonHouse(name = "${name.trim()} 시즌방".take(80))
        val created = SeasonHouseCrew(
            seasonHouse = house,
            crew = this,
            role = SeasonHouseCrewRole.OWNER,
            status = SeasonHouseCrewStatus.ACTIVE
        )
        this.seasonHouseCrews.add(created)
        return created
    }

    fun requireActiveSeasonHouse(): SeasonHouse = requireActiveSeasonHouseLink().seasonHouse

    @get:Transient
    var seasonHouseActive: Boolean
        get() = activeSeasonHouseLink()?.seasonHouse?.active ?: false
        set(value) { requireActiveSeasonHouse().active = value }

    @get:Transient
    var seasonHouseGuestEnabled: Boolean
        get() = activeSeasonHouseLink()?.guestEnabled ?: false
        set(value) { requireActiveSeasonHouseLink().guestEnabled = value }

    @get:Transient
    var teachingEnabled: Boolean
        get() = activeSeasonHouseLink()?.teachingEnabled ?: false
        set(value) { requireActiveSeasonHouseLink().teachingEnabled = value }

    @get:Transient
    var reservationOpenDay: DayOfWeek?
        get() = activeSeasonHouseLink()?.seasonHouse?.openDayOfWeek
        set(value) { requireActiveSeasonHouse().openDayOfWeek = value }

    @get:Transient
    var reservationOpenTime: LocalTime?
        get() = activeSeasonHouseLink()?.seasonHouse?.openTimeKst
        set(value) { requireActiveSeasonHouse().openTimeKst = value }

    @get:Transient
    var reservationOpenOffsetDays: Int?
        get() {
            val h = activeSeasonHouseLink()?.seasonHouse ?: return null
            return if (h.openDayOfWeek == null && h.openOffsetDays == 0) null else h.openOffsetDays
        }
        set(value) { requireActiveSeasonHouse().openOffsetDays = value ?: 0 }

    @get:Transient
    var dailyCapacity: Int
        get() = activeSeasonHouseLink()?.seasonHouse?.dailyCapacity ?: 12
        set(value) { requireActiveSeasonHouse().dailyCapacity = value }

    @get:Transient
    var capacityLimited: Boolean
        get() = activeSeasonHouseLink()?.seasonHouse?.capacityLimited ?: true
        set(value) { requireActiveSeasonHouse().capacityLimited = value }

    @get:Transient
    var reservationPeriodLimitDays: Int
        get() = activeSeasonHouseLink()?.seasonHouse?.bookingWindowDays ?: 7
        set(value) { requireActiveSeasonHouse().bookingWindowDays = value }

    @get:Transient
    var reservationWindowDays: Int?
        get() = activeSeasonHouseLink()?.seasonHouse?.bookingWindowDays
        set(value) { if (value != null) requireActiveSeasonHouse().bookingWindowDays = value }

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

    fun updateCrewIdentity(
        name: String?,
        verifiedSchoolAutoJoinEnabled: Boolean? = null
    ) {
        if (!name.isNullOrBlank()) {
            this.name = name.trim()
        }
        if (verifiedSchoolAutoJoinEnabled != null) {
            this.verifiedSchoolAutoJoinEnabled = verifiedSchoolAutoJoinEnabled
        }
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
        updateCrewIdentity(name, verifiedSchoolAutoJoinEnabled)
        val hasHouseChange = reservationOpenDay != null ||
            reservationOpenTime != null ||
            reservationOpenOffsetDays != null ||
            reservationPeriodLimitDays != null ||
            dailyCapacity != null ||
            capacityLimited != null
        if (hasHouseChange) {
            val house = requireActiveSeasonHouse()
            if (reservationOpenDay != null) house.openDayOfWeek = reservationOpenDay
            if (reservationOpenTime != null) house.openTimeKst = reservationOpenTime
            if (reservationOpenOffsetDays != null) house.openOffsetDays = reservationOpenOffsetDays
            if (reservationPeriodLimitDays != null) house.bookingWindowDays = reservationPeriodLimitDays
            if (dailyCapacity != null) house.dailyCapacity = dailyCapacity
            if (capacityLimited != null) house.capacityLimited = capacityLimited
        }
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
