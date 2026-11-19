package com.boardbuddy.boardbuddyserver.crew.domain

import com.boardbuddy.boardbuddyserver.account.domain.Account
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
@Table(name = "membership_applications")
class MembershipApplication(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id", nullable = false)
    var account: Account,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "crew_id", nullable = false)
    var crew: CoreCrew,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: MembershipApplicationStatus,

    @Column(name = "requires_operator_approval", nullable = false)
    var requiresOperatorApproval: Boolean = false,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "processed_by_membership_id")
    var processedByMembership: CrewMembership? = null,

    @Column(name = "processed_at")
    var processedAt: LocalDateTime? = null,

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    fun approve(processor: CrewMembership, processedAt: LocalDateTime) {
        resolve(MembershipApplicationStatus.APPROVED, processor, processedAt)
    }

    fun approveAutomatically(processedAt: LocalDateTime) {
        if (this.status != MembershipApplicationStatus.PENDING) {
            throw IllegalStateException("Only pending applications can be processed")
        }
        this.status = MembershipApplicationStatus.APPROVED
        this.processedByMembership = null
        this.processedAt = processedAt
    }

    fun approveByDeveloper(processedAt: LocalDateTime) {
        resolve(MembershipApplicationStatus.APPROVED, null, processedAt)
    }

    fun reject(processor: CrewMembership, processedAt: LocalDateTime) {
        resolve(MembershipApplicationStatus.REJECTED, processor, processedAt)
    }

    fun cancel(processedAt: LocalDateTime) {
        if (this.status != MembershipApplicationStatus.PENDING) {
            throw IllegalStateException("Only pending applications can be canceled")
        }
        this.status = MembershipApplicationStatus.CANCELED
        this.processedAt = processedAt
    }

    private fun resolve(
        resolution: MembershipApplicationStatus,
        processor: CrewMembership?,
        processedAt: LocalDateTime
    ) {
        if (this.status != MembershipApplicationStatus.PENDING) {
            throw IllegalStateException("Only pending applications can be processed")
        }
        this.status = resolution
        this.processedByMembership = processor
        this.processedAt = processedAt
    }

    override fun publicCodePrefix(): String {
        return "MA"
    }
}
