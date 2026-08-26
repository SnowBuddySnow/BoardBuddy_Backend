package com.boardbuddy.boardbuddyserver.event.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

@Entity
@Table(name = "event_global_policy")
class EventGlobalPolicy(
    @Id
    var id: Long? = SINGLETON_ID,

    @Column(name = "default_group_capacity", nullable = false)
    var defaultGroupCapacity: Int,

    @Column(name = "max_group_capacity", nullable = false)
    var maxGroupCapacity: Int,

    @Column(name = "max_members_per_school_per_group", nullable = false)
    var maxMembersPerSchoolPerGroup: Int,

    @Column(name = "max_joins_per_day", nullable = false)
    var maxJoinsPerDay: Int,

    @Column(name = "max_joins_per_season", nullable = false)
    var maxJoinsPerSeason: Int,

    @Column(name = "no_show_restriction_days", nullable = false)
    var noShowRestrictionDays: Int,

    @Column(name = "late_cancel_cutoff_hours", nullable = false)
    var lateCancelCutoffHours: Int,

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null
) {

    fun update(
        defaultGroupCapacity: Int,
        maxGroupCapacity: Int,
        maxMembersPerSchoolPerGroup: Int,
        maxJoinsPerDay: Int,
        maxJoinsPerSeason: Int,
        noShowRestrictionDays: Int,
        lateCancelCutoffHours: Int
    ) {
        if (defaultGroupCapacity <= 0 || maxGroupCapacity <= 0 || defaultGroupCapacity > maxGroupCapacity) {
            throw IllegalArgumentException("Default group capacity must be positive and at most max group capacity")
        }
        if (maxMembersPerSchoolPerGroup <= 0 || maxMembersPerSchoolPerGroup > maxGroupCapacity) {
            throw IllegalArgumentException("Max members per school must be positive and at most max group capacity")
        }
        if (maxJoinsPerDay <= 0 || maxJoinsPerSeason <= 0 || noShowRestrictionDays <= 0 || lateCancelCutoffHours < 0) {
            throw IllegalArgumentException("Policy limits must be positive")
        }

        this.defaultGroupCapacity = defaultGroupCapacity
        this.maxGroupCapacity = maxGroupCapacity
        this.maxMembersPerSchoolPerGroup = maxMembersPerSchoolPerGroup
        this.maxJoinsPerDay = maxJoinsPerDay
        this.maxJoinsPerSeason = maxJoinsPerSeason
        this.noShowRestrictionDays = noShowRestrictionDays
        this.lateCancelCutoffHours = lateCancelCutoffHours
    }

    companion object {
        const val SINGLETON_ID: Long = 1L

        fun defaults(): EventGlobalPolicy {
            return EventGlobalPolicy(
                id = SINGLETON_ID,
                defaultGroupCapacity = 10,
                maxGroupCapacity = 15,
                maxMembersPerSchoolPerGroup = 4,
                maxJoinsPerDay = 1,
                maxJoinsPerSeason = 3,
                noShowRestrictionDays = 14,
                lateCancelCutoffHours = 24
            )
        }
    }
}
