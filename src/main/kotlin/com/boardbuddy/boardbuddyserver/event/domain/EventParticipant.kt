package com.boardbuddy.boardbuddyserver.event.domain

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
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

@Entity
@Table(name = "event_participants")
class EventParticipant(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    var event: Event,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    var account: Account,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: ParticipantStatus,

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 20)
    var paymentStatus: PaymentStatus? = null,

    @Column(name = "manager_memo", length = 1000)
    var managerMemo: String? = null,

    @Column(name = "joined_at", nullable = false)
    var joinedAt: LocalDateTime,

    @Column(name = "cancelled_at")
    var cancelledAt: LocalDateTime? = null,

    @Enumerated(EnumType.STRING)
    @Column(name = "consent_target_status", length = 20)
    var consentTargetStatus: ParticipantStatus? = null,

    @Column(name = "consent_due_at")
    var consentDueAt: LocalDateTime? = null,

    @Column(name = "consent_completed_at")
    var consentCompletedAt: LocalDateTime? = null,

    @Column(name = "cancellation_reason", length = 50)
    var cancellationReason: String? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payment_credit_participant_id")
    var paymentCreditParticipant: EventParticipant? = null,

    @Column(name = "declared_school_name", length = 120)
    var declaredSchoolName: String? = null,

    @Column(name = "declared_crew_name", length = 120)
    var declaredCrewName: String? = null,

    @Column(name = "converted_from_non_member_id")
    var convertedFromNonMemberId: Long? = null,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    fun cancel() {
        this.status = ParticipantStatus.CANCELLED
        this.cancelledAt = LocalDateTime.now()
        this.cancellationReason = "PARTICIPANT_REQUEST"
    }

    fun updateManagementDetails(paymentStatus: PaymentStatus?, managerMemo: String?) {
        this.paymentStatus = paymentStatus
        this.managerMemo = if (managerMemo.isNullOrBlank()) null else managerMemo.trim()
    }

    fun initializePaymentStatus(paymentRequired: Boolean) {
        if (paymentRequired && this.paymentStatus == null) {
            this.paymentStatus = PaymentStatus.UNPAID
        }
        if (!paymentRequired) {
            this.paymentStatus = null
        }
    }

    fun beginConsent(targetStatus: ParticipantStatus, dueAt: LocalDateTime) {
        if (targetStatus != ParticipantStatus.JOINED && targetStatus != ParticipantStatus.PENDING) {
            throw IllegalArgumentException("Consent target status must be JOINED or PENDING")
        }
        this.status = ParticipantStatus.CONSENT_PENDING
        this.consentTargetStatus = targetStatus
        this.consentDueAt = dueAt
        this.consentCompletedAt = null
        this.cancelledAt = null
        this.cancellationReason = null
    }

    fun completeConsent(completedAt: LocalDateTime) {
        if (status != ParticipantStatus.CONSENT_PENDING || consentTargetStatus == null) {
            throw IllegalStateException("Participant is not awaiting consent")
        }
        this.status = consentTargetStatus!!
        this.consentCompletedAt = completedAt
        this.consentDueAt = null
        this.cancelledAt = null
        this.cancellationReason = null
    }

    fun cancelForConsentDeadline(cancelledAt: LocalDateTime) {
        this.status = ParticipantStatus.CANCELLED
        this.cancelledAt = cancelledAt
        this.consentDueAt = null
        this.cancellationReason = "CONSENT_DEADLINE_EXPIRED"
    }

    override fun publicCodePrefix(): String {
        return "EP"
    }
}
