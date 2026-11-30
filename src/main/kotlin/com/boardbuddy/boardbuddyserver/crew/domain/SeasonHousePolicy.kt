package com.boardbuddy.boardbuddyserver.crew.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.MapsId
import jakarta.persistence.OneToOne
import jakarta.persistence.Table
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

@Entity
@Table(name = "season_house_policies")
class SeasonHousePolicy(
    @Id
    @Column(name = "crew_id")
    var crewId: Long? = null,

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "crew_id", nullable = false)
    var crew: CoreCrew,

    @Column(name = "is_active", nullable = false)
    var active: Boolean = true,

    @Column(name = "daily_capacity", nullable = false)
    var dailyCapacity: Int = 12,

    @Column(name = "capacity_limited", nullable = false)
    var capacityLimited: Boolean = true,

    @Column(name = "teaching_enabled", nullable = false)
    var teachingEnabled: Boolean = false,

    @Enumerated(EnumType.STRING)
    @Column(name = "open_day_of_week", length = 10)
    var openDayOfWeek: DayOfWeek? = null,

    @Column(name = "open_time_kst")
    var openTimeKst: LocalTime? = null,

    @Column(name = "open_offset_days", nullable = false)
    var openOffsetDays: Int = 0,

    @Column(name = "booking_window_days", nullable = false)
    var bookingWindowDays: Int = 7,

    // Existing policies keep the historical always-open inclusive endpoint until edited.
    @Column(name = "window_count_version", nullable = false)
    var windowCountVersion: Int = 1,

    @Column(name = "cancel_cutoff_day_offset", nullable = false)
    var cancelCutoffDayOffset: Int = 0,

    @Column(name = "cancel_cutoff_time_kst", nullable = false)
    var cancelCutoffTimeKst: LocalTime = DEFAULT_CANCEL_CUTOFF_TIME_KST,

    @Column(name = "guest_enabled", nullable = false)
    var guestEnabled: Boolean = true,

    @Enumerated(EnumType.STRING)
    @Column(name = "guest_approval_mode", nullable = false, length = 32)
    var guestApprovalMode: GuestApprovalMode = GuestApprovalMode.INVITE_REQUIRED,

    @Column(name = "guest_daily_capacity")
    var guestDailyCapacity: Int? = null,

    @Column(name = "guest_per_night_fee_krw", nullable = false)
    var guestPerNightFeeKrw: Int = 0,

    @Column(name = "updated_by_account_id")
    var updatedByAccountId: Long? = null,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
) {
    fun effectiveBookingWindowDays(): Int = if (bookingWindowDays > 0 && windowCountVersion == 1 &&
        (openDayOfWeek == null || openTimeKst == null)) bookingWindowDays + 1 else bookingWindowDays

    fun cancelCutoffDateTimeKst(reservationDate: LocalDate): LocalDateTime {
        return reservationDate.plusDays(cancelCutoffDayOffset.toLong()).atTime(cancelCutoffTimeKst)
    }

    companion object {
        val DEFAULT_CANCEL_CUTOFF_TIME_KST: LocalTime = LocalTime.of(4, 0)
    }
}
