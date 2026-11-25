package com.boardbuddy.boardbuddyserver.reservation.domain

import com.boardbuddy.boardbuddyserver.common.model.PublicCodeEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Transient
import jakarta.persistence.UniqueConstraint
import org.hibernate.annotations.CreationTimestamp
import org.hibernate.annotations.UpdateTimestamp
import java.time.LocalDateTime

@Entity
@Table(
    name = "guests",
    uniqueConstraints = [
        UniqueConstraint(name = "uq_guests_normalized_phone", columnNames = ["normalized_phone_number"])
    ]
)
class ReservationGuest(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,

    @Column(nullable = false, length = 50)
    var name: String,

    @Column(name = "normalized_phone_number", nullable = false, length = 20)
    var normalizedPhoneNumber: String,

    @Column(name = "phone_verified_at", nullable = false)
    var phoneVerifiedAt: LocalDateTime,

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    var createdAt: LocalDateTime? = null,

    @UpdateTimestamp
    @Column(nullable = false)
    var updatedAt: LocalDateTime? = null
) : PublicCodeEntity() {

    @get:Transient
    var phoneNumber: String
        get() = normalizedPhoneNumber
        set(value) { normalizedPhoneNumber = value }

    override fun publicCodePrefix(): String {
        return "GU"
    }
}
