package com.boardbuddy.boardbuddyserver.event.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "event_guest_phones")
class EventGuestPhone(
    @Id
    @Column(length = 64)
    val fingerprint: String,

    @Column(name = "last_digits", nullable = false, length = 4)
    val lastDigits: String
)
