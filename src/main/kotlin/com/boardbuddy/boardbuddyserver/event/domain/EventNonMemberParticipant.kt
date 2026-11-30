package com.boardbuddy.boardbuddyserver.event.domain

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
@Table(name = "event_non_member_participants")
class EventNonMemberParticipant(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_id", nullable = false)
    var event: Event,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "non_member_id", nullable = false)
    var nonMember: NonMemberProfile,

    @Column(name = "declared_school_name", nullable = false, length = 120)
    var declaredSchoolName: String,

    @Column(name = "declared_crew_name", nullable = false, length = 120)
    var declaredCrewName: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: ParticipantStatus,

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", length = 20)
    var paymentStatus: PaymentStatus? = null,

    @Column(name = "manager_memo", length = 1000)
    var managerMemo: String? = null,

    @Column(name = "privacy_version", nullable = false)
    var privacyVersion: Int = 1,

    @Column(name = "joined_at", nullable = false)
    var joinedAt: LocalDateTime,

    @Column(name = "cancelled_at")
    var cancelledAt: LocalDateTime? = null,

    @Column(name = "cancellation_reason", length = 50)
    var cancellationReason: String? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "converted_participant_id")
    var convertedParticipant: EventParticipant? = null,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    fun initializePaymentStatus(paymentRequired: Boolean) {
        if (paymentRequired && paymentStatus == null) {
            paymentStatus = PaymentStatus.UNPAID
        }
        if (!paymentRequired) {
            paymentStatus = null
        }
    }

    fun updateManagementDetails(paymentStatus: PaymentStatus?, managerMemo: String?) {
        this.paymentStatus = paymentStatus
        this.managerMemo = managerMemo?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun cancel(now: LocalDateTime) {
        status = ParticipantStatus.CANCELLED
        cancelledAt = now
        cancellationReason = "PARTICIPANT_REQUEST"
    }

    override fun publicCodePrefix(): String = "EG"

    companion object {
        val ACTIVE_STATUSES = listOf(ParticipantStatus.JOINED, ParticipantStatus.PENDING)
    }
}
