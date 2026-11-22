package com.boardbuddy.boardbuddyserver.crew.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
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
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

@Entity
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

    @Column(name = "season_house_active", nullable = false)
    var seasonHouseActive: Boolean = true,

    @Column(name = "season_house_guest_enabled", nullable = false)
    var seasonHouseGuestEnabled: Boolean = true,

    @Column(name = "teaching_enabled", nullable = false)
    var teachingEnabled: Boolean = false,

    @Column(name = "reservation_window_days")
    var reservationWindowDays: Int? = null,

    @Column(name = "school_verification_required", nullable = false)
    var schoolVerificationRequired: Boolean = false,

    @Column(name = "verified_school_auto_join_enabled", nullable = false)
    var verifiedSchoolAutoJoinEnabled: Boolean = false,

    @Enumerated(EnumType.STRING)
    @Column(name = "reservation_open_day", length = 10)
    var reservationOpenDay: DayOfWeek? = null,

    @Column(name = "reservation_open_time")
    var reservationOpenTime: LocalTime? = null,

    @Column(name = "reservation_open_offset_days")
    var reservationOpenOffsetDays: Int? = null,

    @Column(name = "daily_capacity", nullable = false)
    var dailyCapacity: Int,

    @Column(name = "capacity_limited", nullable = false)
    var capacityLimited: Boolean,

    @Column(name = "reservation_period_limit_days", nullable = false)
    var reservationPeriodLimitDays: Int,

    @Column(name = "crew_pin_hash", nullable = false, length = 120)
    var crewPinHash: String,

    @Column(name = "crew_pin", nullable = false, length = 4)
    var crewPin: String,

    @Column(name = "profile_image_url", length = 500)
    var profileImageUrl: String? = null,

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    fun isActive(): Boolean {
        return this.status == CrewStatus.ACTIVE
    }

    fun isKusbfAssociated(): Boolean {
        return this.affiliatedSchool != null
    }

    fun isSeasonHouseActive(): Boolean {
        return this.seasonHouseActive
    }

    fun isSchoolVerificationRequired(): Boolean {
        return this.schoolVerificationRequired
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
        schoolVerificationRequired: Boolean?,
        verifiedSchoolAutoJoinEnabled: Boolean? = null
    ) {
        if (!name.isNullOrBlank()) {
            this.name = name.trim()
        }
        if (reservationOpenDay != null) this.reservationOpenDay = reservationOpenDay
        if (reservationOpenTime != null) this.reservationOpenTime = reservationOpenTime
        if (reservationOpenOffsetDays != null) this.reservationOpenOffsetDays = reservationOpenOffsetDays
        if (reservationPeriodLimitDays != null) this.reservationPeriodLimitDays = reservationPeriodLimitDays
        if (dailyCapacity != null) this.dailyCapacity = dailyCapacity
        if (capacityLimited != null) this.capacityLimited = capacityLimited
        if (schoolVerificationRequired != null) this.schoolVerificationRequired = schoolVerificationRequired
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
