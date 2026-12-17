package com.boardbuddy.boardbuddyserver.crew.domain

import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

@Entity
@Table(name = "season_houses")
class SeasonHouse(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @Column(nullable = false, length = 80)
    var name: String,

    @Column(name = "is_active", nullable = false)
    var active: Boolean = true,

    @Column(name = "daily_capacity", nullable = false)
    var dailyCapacity: Int = 12,

    @Column(name = "capacity_limited", nullable = false)
    var capacityLimited: Boolean = true,

    @Enumerated(EnumType.STRING)
    @Column(name = "open_day_of_week", length = 10)
    var openDayOfWeek: DayOfWeek? = null,

    @Column(name = "open_time_kst")
    var openTimeKst: LocalTime? = null,

    @Column(name = "open_offset_days", nullable = false)
    var openOffsetDays: Int = 0,

    @Column(name = "booking_window_days", nullable = false)
    var bookingWindowDays: Int = 7,

    // Existing houses keep the historical always-open inclusive endpoint until edited.
    @Column(name = "window_count_version", nullable = false)
    var windowCountVersion: Int = 1,

    @Enumerated(EnumType.STRING)
    @Column(name = "cancel_cutoff_mode", nullable = false, length = 20)
    var cancelCutoffMode: CancelCutoffMode = CancelCutoffMode.STAY_DATE,

    @Enumerated(EnumType.STRING)
    @Column(name = "cancel_cutoff_day_of_week", nullable = false, length = 10)
    var cancelCutoffDayOfWeek: DayOfWeek = DayOfWeek.FRIDAY,

    @Column(name = "cancel_cutoff_day_offset", nullable = false)
    var cancelCutoffDayOffset: Int = 0,

    @Column(name = "cancel_cutoff_time_kst", nullable = false)
    var cancelCutoffTimeKst: LocalTime = DEFAULT_CANCEL_CUTOFF_TIME_KST,

    @Column(name = "guest_daily_capacity")
    var guestDailyCapacity: Int? = null,

    // Post-deadline applications for remaining seats; stored values survive turning the feature off.
    @Column(name = "late_application_enabled", nullable = false)
    var lateApplicationEnabled: Boolean = false,

    @Enumerated(EnumType.STRING)
    @Column(name = "late_application_approval_mode", nullable = false, length = 20)
    var lateApplicationApprovalMode: LateApplicationApprovalMode = LateApplicationApprovalMode.AUTO_APPROVE,

    @Column(name = "late_application_same_day_blocked", nullable = false)
    var lateApplicationSameDayBlocked: Boolean = false,

    @Version
    @Column(nullable = false)
    var version: Long = 0,

    @Column(name = "updated_by_account_id")
    var updatedByAccountId: Long? = null,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    fun effectiveBookingWindowDays(): Int = if (bookingWindowDays > 0 && windowCountVersion == 1 &&
        (openDayOfWeek == null || openTimeKst == null)) bookingWindowDays + 1 else bookingWindowDays

    fun cancelCutoffDateTimeKst(reservationDate: LocalDate): LocalDateTime {
        val cutoffDate = when (cancelCutoffMode) {
            CancelCutoffMode.STAY_DATE -> reservationDate.plusDays(cancelCutoffDayOffset.toLong())
            CancelCutoffMode.PREVIOUS_WEEK, CancelCutoffMode.BOOKING_PERIOD -> reservationDate
                .with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .minusWeeks(1).plusDays(cancelCutoffDayOfWeek.value.toLong() - 1)
        }
        return cutoffDate.atTime(cancelCutoffTimeKst)
    }

    override fun publicCodePrefix(): String = "SH"

    companion object {
        val DEFAULT_CANCEL_CUTOFF_TIME_KST: LocalTime = LocalTime.of(4, 0)
    }
}
