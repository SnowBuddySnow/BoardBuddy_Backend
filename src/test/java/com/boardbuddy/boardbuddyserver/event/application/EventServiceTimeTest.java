package com.boardbuddy.boardbuddyserver.event.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository;
import com.boardbuddy.boardbuddyserver.event.domain.Event;
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus;
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventAllowedCrewRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(MockitoExtension.class)
class EventServiceTimeTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Mock AccountRepository accountRepository;
    @Mock CrewMembershipRepository crewMembershipRepository;
    @Mock OrganizerGroupService organizerGroupService;
    @Mock EventRepository eventRepository;
    @Mock EventParticipantRepository participantRepository;
    @Mock EventAllowedCrewRepository allowedCrewRepository;
    @Mock EventParticipantConsentRepository participantConsentRepository;
    @Mock EventConsentService consentService;

    @Test
    void eventCanBeJoinedAfterApplicationStartInApplicationTimezone() {
        Clock clock = Clock.fixed(Instant.parse("2035-08-17T13:32:00Z"), SEOUL);
        EventService service = serviceWith(clock);
        Account account = Account.builder().id(1L).isPlatformAdmin(true).build();
        Event event = joinableEvent(LocalDateTime.of(2035, 8, 17, 22, 31));

        assertThat(service.canJoinEvent(account, event)).isTrue();
    }

    @Test
    void eventCannotBeJoinedBeforeApplicationStartInApplicationTimezone() {
        Clock clock = Clock.fixed(Instant.parse("2035-08-17T13:30:00Z"), SEOUL);
        EventService service = serviceWith(clock);
        Account account = Account.builder().id(1L).isPlatformAdmin(true).build();
        Event event = joinableEvent(LocalDateTime.of(2035, 8, 17, 22, 31));

        assertThat(service.canJoinEvent(account, event)).isFalse();
    }

    private EventService serviceWith(Clock clock) {
        return new EventService(
                clock,
                accountRepository,
                crewMembershipRepository,
                organizerGroupService,
                eventRepository,
                participantRepository,
                allowedCrewRepository,
                participantConsentRepository,
                consentService
        );
    }

    private Event joinableEvent(LocalDateTime applicationStartsAt) {
        return Event.builder()
                .id(10L)
                .applicationStartsAt(applicationStartsAt)
                .capacity(10)
                .kusbfAssociated(false)
                .status(EventStatus.OPEN)
                .joinPolicy(JoinPolicy.INSTANT)
                .build();
    }
}
