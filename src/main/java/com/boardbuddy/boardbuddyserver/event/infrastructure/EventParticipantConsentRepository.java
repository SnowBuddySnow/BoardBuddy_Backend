package com.boardbuddy.boardbuddyserver.event.infrastructure;

import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EventParticipantConsentRepository extends JpaRepository<EventParticipantConsent, Long> {
    List<EventParticipantConsent> findByParticipantIdOrderByConsentItemDisplayOrderAsc(Long participantId);
    List<EventParticipantConsent> findByParticipantEventIdOrderByParticipantIdAscConsentItemDisplayOrderAsc(Long eventId);
    boolean existsByConsentItemEventId(Long eventId);
}
