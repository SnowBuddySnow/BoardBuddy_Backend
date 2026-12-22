package com.boardbuddy.boardbuddyserver.reservation.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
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
import java.time.LocalDate
import java.time.LocalDateTime

@Entity
@Table(
    name = "reservations",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uq_reservations_active_day_account",
            columnNames = ["reservation_day_id", "participant_account_id", "active_participant_key"]
        ),
        UniqueConstraint(
            name = "uq_reservations_active_day_guest",
            columnNames = ["reservation_day_id", "guest_id", "active_guest_key"]
        )
    ]
)
class ReservationBooking(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reservation_day_id", nullable = false)
    var reservationDay: ReservationDay,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "booking_crew_id", nullable = false)
    var bookingCrew: CoreCrew,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "participant_account_id")
    var participantAccount: Account? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "guest_id")
    var guest: ReservationGuest? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requested_by_account_id", nullable = false)
    var requestedByAccount: Account,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "guest_invitation_id")
    var guestInvitation: GuestInvitation? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_season_pass_id")
    var memberSeasonPass: SeasonPass? = null,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: ReservationStatus,

    @Column(name = "manager_memo", length = 500)
    var managerMemo: String? = null,

    @Column(name = "stay_policy_version")
    var stayPolicyVersion: Int? = null,

    @Column(name = "stay_policy_accepted_at")
    var stayPolicyAcceptedAt: LocalDateTime? = null,

    @Column(name = "stay_completed", nullable = false)
    var stayCompleted: Boolean = false,

    @Column(name = "stay_completed_by")
    var stayCompletedBy: Long? = null,

    @Column(name = "stay_completed_at")
    var stayCompletedAt: LocalDateTime? = null,

    @Column(name = "teaching_requested", nullable = false)
    var teachingRequested: Boolean = false,

    /** 이번만 동의: the member shared their phone number with the house managers for this stay. */
    @Column(name = "phone_shared", nullable = false)
    var phoneShared: Boolean = false,

    /** When 이번만 동의 was given; null if it never was, or on stays from before this was kept. */
    @Column(name = "phone_shared_at")
    var phoneSharedAt: LocalDateTime? = null,

    @Column(name = "waitlist_position")
    var waitlistPosition: Int? = null,

    @Enumerated(EnumType.STRING)
    @Column(name = "waitlist_reason", length = 30)
    var waitlistReason: WaitlistReason? = null,

    @Column(name = "quota_overridden", nullable = false)
    var quotaOverridden: Boolean = false,

    /** Created after the house's booking deadline for a remaining seat. */
    @Column(name = "late_application", nullable = false)
    var lateApplication: Boolean = false,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "approved_by_account_id")
    var approvedByAccount: Account? = null,

    @Column(name = "approved_at")
    var approvedAt: LocalDateTime? = null,

    @Column(name = "confirmed_at")
    var confirmedAt: LocalDateTime? = null,

    @Column(name = "waiting_at")
    var waitingAt: LocalDateTime? = null,

    @Column(name = "promoted_at")
    var promotedAt: LocalDateTime? = null,

    @Column(name = "active_participant_key", insertable = false, updatable = false)
    var activeParticipantKey: Byte? = null,

    @Column(name = "active_guest_key", insertable = false, updatable = false)
    var activeGuestKey: Byte? = null,

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null,

    @Column(name = "canceled_at")
    var canceledAt: LocalDateTime? = null
) : PublicCodeEntity() {

    /**
     * A confirmed stay counts as used once its night has passed, so managers no longer mark each
     * stay. The stored flag only keeps completions recorded before this rule.
     */
    fun isStayCompleted(today: LocalDate): Boolean =
        status == ReservationStatus.CONFIRMED && (stayCompleted || reservationDay.reservationDate < today)

    fun isActive(): Boolean {
        return this.status != ReservationStatus.CANCELED && this.status != ReservationStatus.REJECTED
    }

    fun isConfirmed(): Boolean {
        return this.status == ReservationStatus.CONFIRMED
    }

    fun isWaiting(): Boolean {
        return this.status == ReservationStatus.WAITING
    }

    fun isPendingApproval(): Boolean {
        return this.status == ReservationStatus.PENDING_APPROVAL
    }

    fun markPendingApproval() {
        this.status = ReservationStatus.PENDING_APPROVAL
        this.confirmedAt = null
        this.waitingAt = null
        this.waitlistPosition = null
        this.waitlistReason = null
    }

    fun markConfirmed(now: LocalDateTime) {
        this.status = ReservationStatus.CONFIRMED
        this.confirmedAt = now
        this.waitingAt = null
        this.waitlistPosition = null
        this.waitlistReason = null
    }

    fun markWaiting(waitlistPosition: Int, now: LocalDateTime, reason: WaitlistReason? = null) {
        this.status = ReservationStatus.WAITING
        this.waitlistPosition = waitlistPosition
        this.waitlistReason = reason
        this.waitingAt = now
    }

    fun approve(approver: Account, now: LocalDateTime) {
        require(this.status == ReservationStatus.PENDING_APPROVAL) { "승인 대기 상태의 예약만 승인할 수 있습니다." }
        this.approvedByAccount = approver
        this.approvedAt = now
    }

    fun approveFromWaitlist(approver: Account, now: LocalDateTime) {
        require(this.status == ReservationStatus.WAITING) { "대기 상태의 예약만 직접 승인할 수 있습니다." }
        this.status = ReservationStatus.CONFIRMED
        this.quotaOverridden = true
        this.approvedByAccount = approver
        this.approvedAt = now
        this.confirmedAt = now
        this.promotedAt = now
        this.waitlistPosition = null
        this.waitlistReason = null
    }

    fun reject(approver: Account, now: LocalDateTime) {
        require(this.status == ReservationStatus.PENDING_APPROVAL) { "승인 대기 상태의 예약만 반려할 수 있습니다." }
        this.status = ReservationStatus.REJECTED
        this.approvedByAccount = approver
        this.approvedAt = now
        this.canceledAt = now
        this.waitlistPosition = null
        this.waitlistReason = null
    }

    fun promote(now: LocalDateTime) {
        this.status = ReservationStatus.CONFIRMED
        this.promotedAt = now
        this.confirmedAt = now
        this.waitlistPosition = null
        this.waitlistReason = null
    }

    fun cancel(now: LocalDateTime) {
        if (!isActive()) {
            throw IllegalStateException("Reservation is already canceled")
        }
        this.status = ReservationStatus.CANCELED
        this.canceledAt = now
        this.waitlistPosition = null
        this.waitlistReason = null
    }

    fun updateManagerMemo(managerMemo: String?) {
        this.managerMemo = if (managerMemo.isNullOrBlank()) null else managerMemo.trim()
    }

    fun updateTeachingRequested(teachingRequested: Boolean) {
        if (!isActive() || this.participantAccount == null) {
            throw IllegalStateException("Teaching can only be changed for an active member reservation")
        }
        this.teachingRequested = teachingRequested
    }

    override fun publicCodePrefix(): String {
        return "RS"
    }
}
