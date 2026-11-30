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
import java.time.LocalDateTime

@Entity
@Table(name = "crew_memberships")
class CrewMembership(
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
    var role: CrewRole,

    @Column(name = "manager_access", nullable = false)
    var managerAccess: Boolean = false,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: CrewMembershipStatus,

    @Column(name = "joined_at", nullable = false)
    var joinedAt: LocalDateTime,

    @Column(name = "left_at")
    var leftAt: LocalDateTime? = null,

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null
) {

    fun changeRole(role: CrewRole) {
        if (this.status != CrewMembershipStatus.ACTIVE) {
            throw IllegalStateException("Only active memberships can change role")
        }
        this.role = role
        if (role != CrewRole.CREW_CAPTAIN) {
            managerAccess = role == CrewRole.CREW_MANAGER
        }
    }

    fun updateManagerAccess(managerAccess: Boolean) {
        if (this.status != CrewMembershipStatus.ACTIVE) {
            throw IllegalStateException("Only active memberships can change access")
        }
        this.managerAccess = managerAccess
    }

    fun hasManagerAccess(): Boolean {
        return role == CrewRole.CREW_MANAGER || role == CrewRole.CREW_CAPTAIN
    }

    fun remove(removedAt: LocalDateTime) {
        leave(removedAt)
        status = CrewMembershipStatus.REMOVED
    }

    fun leave(leftAt: LocalDateTime) {
        if (status != CrewMembershipStatus.ACTIVE) {
            throw IllegalStateException("Only an active crew membership can be left")
        }
        status = CrewMembershipStatus.LEFT
        managerAccess = false
        this.leftAt = leftAt
    }
}
