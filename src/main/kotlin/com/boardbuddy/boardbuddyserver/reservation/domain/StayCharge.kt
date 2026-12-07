package com.boardbuddy.boardbuddyserver.reservation.domain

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
import jakarta.persistence.OneToOne
import jakarta.persistence.Table
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

/**
 * Unified 3NF payment ledger for season house stays:
 * - PASS_FEE: linked to member_season_pass_id (이용권비 / 예약금)
 * - STAY_USAGE_FEE: linked to reservation_id (실제 이용금 for regular members or per-night guest fee)
 */
@Entity
@Table(name = "stay_charges")
class StayCharge(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @Enumerated(EnumType.STRING)
    @Column(name = "charge_kind", nullable = false, length = 20)
    var chargeKind: StayChargeKind,

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_season_pass_id", unique = true)
    var memberSeasonPass: SeasonPass? = null,

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reservation_id", unique = true)
    var reservation: ReservationBooking? = null,

    @Column(name = "amount_krw", nullable = false)
    var amountKrw: Int = 0,

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 20)
    var paymentStatus: StayChargeStatus = StayChargeStatus.UNPAID,

    @Column(name = "depositor_name", length = 50)
    var depositorName: String? = null,

    @Column(name = "paid_at")
    var paidAt: LocalDateTime? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "verified_by_account_id")
    var verifiedBy: Account? = null,

    @Column(length = 300)
    var note: String? = null,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
) {
    /**
     * Most members stay on a prepaid pass, so having nothing to collect is the default. A stay
     * charge only becomes a settlement item once it carries an amount; 0원 rows are treated as
     * no charge everywhere instead of as unpaid.
     */
    fun isBillable(): Boolean = amountKrw > 0

    fun updateSettlement(
        amountKrw: Int?,
        paymentStatus: StayChargeStatus,
        depositorName: String?,
        note: String?,
        verifier: Account,
        now: LocalDateTime
    ) {
        if (amountKrw != null) {
            require(amountKrw >= 0) { "금액은 0원 이상이어야 합니다." }
            this.amountKrw = amountKrw
        }
        this.paymentStatus = paymentStatus
        this.depositorName = depositorName?.trim()?.ifBlank { null }
        this.note = note?.trim()?.ifBlank { null }
        this.verifiedBy = verifier
        this.paidAt = if (paymentStatus == StayChargeStatus.PAID) (this.paidAt ?: now) else null
    }
}
