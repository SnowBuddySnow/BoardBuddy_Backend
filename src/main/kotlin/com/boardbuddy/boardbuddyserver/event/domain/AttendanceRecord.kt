package com.boardbuddy.boardbuddyserver.event.domain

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
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

@Entity
@Table(
    name = "attendance_records",
    uniqueConstraints = [
        UniqueConstraint(name = "uq_attendance_participant", columnNames = ["event_participant_id"])
    ]
)
class AttendanceRecord(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "event_participant_id", nullable = false)
    var participant: EventParticipant,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var status: AttendanceStatus,

    @Column(name = "marked_at")
    var markedAt: LocalDateTime? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "marked_by_account_id")
    var markedByAccount: Account? = null,

    @Column(length = 500)
    var note: String? = null,

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    fun mark(status: AttendanceStatus, manager: Account, note: String?) {
        this.status = status
        this.markedByAccount = manager
        this.note = note
        this.markedAt = LocalDateTime.now()
    }

    override fun publicCodePrefix(): String {
        return "AT"
    }
}
