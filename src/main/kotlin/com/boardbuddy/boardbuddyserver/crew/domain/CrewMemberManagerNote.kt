package com.boardbuddy.boardbuddyserver.crew.domain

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
import jakarta.persistence.Table
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Manager-only private notes and penalty-point ledger per crew membership.
 * Never exposed to non-manager API responses.
 */
@Entity
@Table(name = "crew_member_manager_notes")
class CrewMemberManagerNote(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "membership_id", nullable = false)
    var membership: CrewMembership,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var category: ManagerNoteCategory = ManagerNoteCategory.GENERAL,

    @Column(name = "occurred_on")
    var occurredOn: LocalDate? = null,

    @Column(name = "penalty_delta", nullable = false)
    var penaltyDelta: Int = 0,

    @Column(nullable = false, length = 1000)
    var content: String,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_account_id", nullable = false)
    var author: Account,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null,

    @Column(name = "deleted_at")
    var deletedAt: LocalDateTime? = null
) {
    fun softDelete(now: LocalDateTime) {
        this.deletedAt = now
    }
}
