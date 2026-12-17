package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface ReservationGuestRepository : JpaRepository<ReservationGuest, Long> {
    // Serialize first verification across independent invitations on the existing unique phone key.
    // Never change a stored name, even if the submitted name differs.
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query(value = """
        INSERT INTO guests (public_code, name, normalized_phone_number, phone_verified_at)
        VALUES (:code, :name, :phone, :verifiedAt)
        ON DUPLICATE KEY UPDATE id = id
    """, nativeQuery = true)
    fun insertIfAbsent(code: String, name: String, phone: String, verifiedAt: java.time.LocalDateTime)

    fun findByNormalizedPhoneNumber(normalizedPhoneNumber: String): Optional<ReservationGuest>
}
