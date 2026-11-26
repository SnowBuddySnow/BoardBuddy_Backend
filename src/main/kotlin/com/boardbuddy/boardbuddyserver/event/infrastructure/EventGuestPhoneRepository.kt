package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventGuestPhone
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface EventGuestPhoneRepository : JpaRepository<EventGuestPhone, String> {
    // The same identity row serializes SMS quota reservations across events.
    @Modifying
    @Query(
        value = """
            INSERT INTO event_guest_phones (fingerprint, last_digits)
            VALUES (:fingerprint, :lastDigits)
            ON DUPLICATE KEY UPDATE fingerprint = :fingerprint
        """,
        nativeQuery = true
    )
    fun lockIdentity(fingerprint: String, lastDigits: String): Int

    @Modifying
    @Query(
        value = """
            DELETE FROM event_guest_phones
            WHERE NOT EXISTS (
                SELECT 1 FROM event_guest_phone_challenges challenge
                WHERE challenge.phone_fingerprint = event_guest_phones.fingerprint
            ) AND NOT EXISTS (
                SELECT 1 FROM event_guest_applications application
                WHERE application.phone_fingerprint = event_guest_phones.fingerprint
            )
        """,
        nativeQuery = true
    )
    fun deleteUnreferenced(): Int
}
