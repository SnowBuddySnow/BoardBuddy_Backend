package com.boardbuddy.boardbuddyserver.reservation.infrastructure

import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface ReservationGuestRepository : JpaRepository<ReservationGuest, Long> {
    fun findByNormalizedPhoneNumber(normalizedPhoneNumber: String): Optional<ReservationGuest>
}
