package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsent
import org.springframework.data.jpa.repository.JpaRepository

interface EventParticipantConsentRepository : JpaRepository<EventParticipantConsent, Long> {
    fun findByParticipantIdOrderByConsentItemDisplayOrderAsc(participantId: Long): List<EventParticipantConsent>
    fun findByParticipantEventIdOrderByParticipantIdAscConsentItemDisplayOrderAsc(eventId: Long): List<EventParticipantConsent>
    fun existsByConsentItemEventId(eventId: Long): Boolean
}
