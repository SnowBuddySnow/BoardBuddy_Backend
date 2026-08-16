package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsentDraft;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EventParticipantConsentDraftRepository extends JpaRepository<EventParticipantConsentDraft, Long> {
    List<EventParticipantConsentDraft> findByParticipantIdOrderByConsentItemDisplayOrderAsc(Long participantId);
    void deleteByParticipantId(Long participantId);
}
