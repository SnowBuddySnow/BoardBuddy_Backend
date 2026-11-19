package com.boardbuddy.boardbuddyserver.reservation.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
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

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "participant_account_id")
    var participantAccount: Account? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "guest_id")
    var guest: ReservationGuest? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requested_by_account_id", nullable = false)
    var requestedByAccount: Account,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: ReservationStatus,

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 20)
    var paymentStatus: PaymentStatus? = null,

    @Column(name = "manager_memo", length = 1000)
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

    @Column(name = "waitlist_position")
    var waitlistPosition: Int? = null,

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

    fun isActive(): Boolean {
        return this.status != ReservationStatus.CANCELED
    }

    fun isConfirmed(): Boolean {
        return this.status == ReservationStatus.CONFIRMED
    }

    fun isWaiting(): Boolean {
        return this.status == ReservationStatus.WAITING
    }

    fun markConfirmed(now: LocalDateTime) {
        this.status = ReservationStatus.CONFIRMED
        this.confirmedAt = now
        this.waitingAt = null
        this.waitlistPosition = null
    }

    fun markWaiting(waitlistPosition: Int, now: LocalDateTime) {
        this.status = ReservationStatus.WAITING
        this.waitlistPosition = waitlistPosition
        this.waitingAt = now
    }

    fun promote(now: LocalDateTime) {
        this.status = ReservationStatus.CONFIRMED
        this.promotedAt = now
        this.confirmedAt = now
        this.waitlistPosition = null
    }

    fun cancel(now: LocalDateTime) {
        if (this.status == ReservationStatus.CANCELED) {
            throw IllegalStateException("Reservation is already canceled")
        }
        this.status = ReservationStatus.CANCELED
        this.canceledAt = now
        this.waitlistPosition = null
    }

    fun updateManagementDetails(paymentStatus: PaymentStatus?, managerMemo: String?) {
        this.paymentStatus = paymentStatus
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
