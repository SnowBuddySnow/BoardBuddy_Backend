package com.boardbuddy.boardbuddyserver.event.domain

import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

@Entity
@Table(name = "event_organizer_groups")
class EventOrganizerGroup(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @Column(nullable = false, length = 100)
    var name: String,

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    val crewHosted: Boolean
        get() = publicCode == CREW_HOSTED_CODE

    companion object {
        // Contains characters excluded from generated organizer group codes.
        const val CREW_HOSTED_CODE = "OG-CREWLINK"
    }

    override fun publicCodePrefix(): String {
        return "OG"
    }
}
