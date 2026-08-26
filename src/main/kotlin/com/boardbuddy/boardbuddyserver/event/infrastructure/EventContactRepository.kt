package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventContact
import org.springframework.data.jpa.repository.JpaRepository
import java.util.Optional

interface EventContactRepository : JpaRepository<EventContact, Long> {
    fun findByEvent(event: Event): Optional<EventContact>
}
