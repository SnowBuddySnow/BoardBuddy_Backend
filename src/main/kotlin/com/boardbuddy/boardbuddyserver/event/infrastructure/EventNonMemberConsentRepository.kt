package com.boardbuddy.boardbuddyserver.event.infrastructure

import com.boardbuddy.boardbuddyserver.event.domain.EventNonMemberConsent
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

@Repository
interface EventNonMemberConsentRepository : JpaRepository<EventNonMemberConsent, Long> {
    @EntityGraph(attributePaths = ["consentItem"])
    fun findByParticipantIdOrderByConsentItemDisplayOrderAscConsentItemIdAsc(participantId: Long): List<EventNonMemberConsent>

    @EntityGraph(attributePaths = ["consentItem"])
    fun findByParticipantIdIn(participantIds: Collection<Long>): List<EventNonMemberConsent>

    fun deleteByParticipantId(participantId: Long)
}
