package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsentDraft
import org.springframework.data.jpa.repository.JpaRepository

interface EventParticipantConsentDraftRepository : JpaRepository<EventParticipantConsentDraft, Long> {
    fun findByParticipantIdOrderByConsentItemDisplayOrderAsc(participantId: Long): List<EventParticipantConsentDraft>
    fun deleteByParticipantId(participantId: Long)
}
