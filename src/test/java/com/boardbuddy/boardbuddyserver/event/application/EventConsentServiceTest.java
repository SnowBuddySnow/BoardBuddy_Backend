package com.boardbuddy.boardbuddyserver.event.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository;
import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory;
import com.boardbuddy.boardbuddyserver.event.domain.ConsentResponseType;
import com.boardbuddy.boardbuddyserver.event.domain.Event;
import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsent;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsentDraft;
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventConsentItemRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentDraftRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventConsentServiceTest {

    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-07-23T12:00:00Z"),
            ZoneId.of("Asia/Seoul")
    );
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 7, 23, 21, 0);

    @Mock AccountRepository accountRepository;
    @Mock AccountProfileRepository accountProfileRepository;
    @Mock EventRepository eventRepository;
    @Mock EventParticipantRepository participantRepository;
    @Mock EventConsentItemRepository consentItemRepository;
    @Mock EventParticipantConsentRepository participantConsentRepository;
    @Mock EventParticipantConsentDraftRepository participantConsentDraftRepository;
    @Mock ManagerActionLogRepository managerActionLogRepository;
    @Mock OrganizerGroupService organizerGroupService;
    @Mock SimpleXlsxWriter xlsxWriter;

    private EventConsentService service;

    @BeforeEach
    void setUp() {
        service = new EventConsentService(
                CLOCK,
                accountRepository,
                accountProfileRepository,
                eventRepository,
                participantRepository,
                consentItemRepository,
                participantConsentRepository,
                participantConsentDraftRepository,
                managerActionLogRepository,
                organizerGroupService,
                xlsxWriter
        );
    }

    @Test
    void joiningWithConsentItemsHoldsTheSlotUntilTheDeadline() {
        Event event = Event.builder().id(10L).consentWindowMinutes(7).build();
        EventParticipant participant = EventParticipant.builder()
                .status(ParticipantStatus.JOINED)
                .build();
        when(consentItemRepository.countByEventId(10L)).thenReturn(2L);

        boolean prepared = service.prepareForConsent(event, participant, ParticipantStatus.JOINED);

        assertThat(prepared).isTrue();
        assertThat(participant.getStatus()).isEqualTo(ParticipantStatus.CONSENT_PENDING);
        assertThat(participant.getConsentTargetStatus()).isEqualTo(ParticipantStatus.JOINED);
        assertThat(participant.getConsentDueAt()).isEqualTo(NOW.plusMinutes(7));
    }

    @Test
    void participantDraftCanBeSavedAndRestoredBeforeFinalSubmission() {
        Account account = Account.builder().id(20L).build();
        Event event = Event.builder().id(10L).build();
        EventParticipant participant = EventParticipant.builder()
                .id(30L)
                .event(event)
                .account(account)
                .status(ParticipantStatus.JOINED)
                .build();
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10));
        EventConsentItem phone = consentItem(1L, true, 0, "a".repeat(64), ConsentResponseType.PHONE);

        when(accountRepository.findById(20L)).thenReturn(Optional.of(account));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
                .thenReturn(Optional.of(participant));
        when(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
                .thenReturn(List.of(phone));

        EventConsentService.ParticipantConsentState result = service.saveDraft(
                20L,
                10L,
                List.of(new EventConsentService.ConsentResponseCommand(
                        1L,
                        1,
                        "a".repeat(64),
                        null,
                        "010-1234-5678"
                ))
        );

        assertThat(result.responses()).isEmpty();
        assertThat(result.drafts())
                .extracting(EventParticipantConsentDraft::getResponseText)
                .containsExactly("010-1234-5678");
        verify(participantConsentDraftRepository).deleteByParticipantId(30L);
        verify(participantConsentDraftRepository).flush();
        verify(participantConsentDraftRepository).saveAll(result.drafts());
    }

    @Test
    void managerResponseSheetMasksPrivateValuesByDefault() {
        Account manager = Account.builder().id(20L).build();
        Account participantAccount = Account.builder().id(21L).build();
        EventOrganizerGroup group = EventOrganizerGroup.builder().id(40L).name("Organizer").build();
        Event event = Event.builder()
                .id(10L)
                .title("Safety day")
                .createdByUserId(20L)
                .organizerGroup(group)
                .build();
        EventParticipant participant = EventParticipant.builder()
                .id(30L)
                .event(event)
                .account(participantAccount)
                .status(ParticipantStatus.JOINED)
                .joinedAt(NOW.minusHours(1))
                .consentCompletedAt(NOW.minusMinutes(30))
                .build();
        EventConsentItem phone = consentItem(1L, true, 0, "a".repeat(64), ConsentResponseType.PHONE);
        EventParticipantConsent answer = EventParticipantConsent.builder()
                .participant(participant)
                .consentItem(phone)
                .responseText("010-1234-5678")
                .respondedAt(NOW.minusMinutes(30))
                .documentVersion(1)
                .contentHash("a".repeat(64))
                .titleSnapshot(phone.getTitle())
                .contentSnapshot(phone.getContent())
                .build();
        AccountProfile profile = AccountProfile.builder()
                .accountId(21L)
                .account(participantAccount)
                .displayName("Participant Kim")
                .build();

        when(accountRepository.findById(20L)).thenReturn(Optional.of(manager));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(organizerGroupService.canManageParties(manager, 40L)).thenReturn(true);
        when(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L)).thenReturn(List.of(phone));
        when(participantRepository.findByEventId(10L)).thenReturn(List.of(participant));
        when(accountProfileRepository.findByAccountIdIn(any())).thenReturn(List.of(profile));
        when(participantConsentRepository.findByParticipantEventIdOrderByParticipantIdAscConsentItemDisplayOrderAsc(10L))
                .thenReturn(List.of(answer));

        EventConsentService.ManagerResponseSheet sheet = service.getManagerResponseSheet(20L, 10L);

        assertThat(sheet.canRevealSensitive()).isTrue();
        assertThat(sheet.privateValuesRevealed()).isFalse();
        assertThat(sheet.items()).extracting(EventConsentService.ManagerResponseItem::privacyLevel)
                .containsExactly(EventConsentService.PrivacyLevel.PERSONAL);
        assertThat(sheet.participants().getFirst().displayName()).isEqualTo("Participant Kim");
        assertThat(sheet.participants().getFirst().answers().getFirst())
                .satisfies(maskedAnswer -> {
                    assertThat(maskedAnswer.masked()).isTrue();
                    assertThat(maskedAnswer.responseText()).isEqualTo("•••-••••-5678");
                });
    }

    @Test
    void allRequiredAndOptionalResponsesCompleteRegistration() {
        Account account = Account.builder().id(20L).build();
        Event event = Event.builder().id(10L).build();
        EventParticipant participant = EventParticipant.builder()
                .id(30L)
                .event(event)
                .account(account)
                .status(ParticipantStatus.JOINED)
                .build();
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10));
        EventConsentItem required = consentItem(1L, true, 0, "a".repeat(64));
        EventConsentItem optional = consentItem(2L, false, 1, "b".repeat(64));

        when(accountRepository.findById(20L)).thenReturn(Optional.of(account));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
                .thenReturn(Optional.of(participant));
        when(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
                .thenReturn(List.of(required, optional));
        when(participantConsentRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(30L))
                .thenReturn(List.of());

        EventConsentService.ParticipantConsentState result = service.submitResponses(
                20L,
                10L,
                List.of(
                        new EventConsentService.ConsentResponseCommand(1L, 1, "a".repeat(64), true, null),
                        new EventConsentService.ConsentResponseCommand(2L, 1, "b".repeat(64), false, null)
                ),
                "127.0.0.1",
                "test-agent"
        );

        assertThat(result.participant().getStatus()).isEqualTo(ParticipantStatus.JOINED);
        assertThat(result.participant().getConsentCompletedAt()).isEqualTo(NOW);
        ArgumentCaptor<EventParticipantConsent> responseCaptor =
                ArgumentCaptor.forClass(EventParticipantConsent.class);
        verify(participantConsentRepository, org.mockito.Mockito.times(2)).save(responseCaptor.capture());
        assertThat(responseCaptor.getAllValues())
                .extracting(EventParticipantConsent::getAgreed)
                .containsExactly(true, false);
    }

    @Test
    void refusingARequiredItemDoesNotCompleteRegistration() {
        Account account = Account.builder().id(20L).build();
        Event event = Event.builder().id(10L).build();
        EventParticipant participant = EventParticipant.builder()
                .id(30L)
                .event(event)
                .account(account)
                .status(ParticipantStatus.JOINED)
                .build();
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10));
        EventConsentItem required = consentItem(1L, true, 0, "a".repeat(64));

        when(accountRepository.findById(20L)).thenReturn(Optional.of(account));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
                .thenReturn(Optional.of(participant));
        when(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
                .thenReturn(List.of(required));

        assertThatThrownBy(() -> service.submitResponses(
                20L,
                10L,
                List.of(new EventConsentService.ConsentResponseCommand(1L, 1, "a".repeat(64), false, null)),
                null,
                null
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Required consent");
        assertThat(participant.getStatus()).isEqualTo(ParticipantStatus.CONSENT_PENDING);
    }

    @Test
    void expiredConsentCancelsTheApplication() {
        Account account = Account.builder().id(20L).build();
        Event event = Event.builder().id(10L).build();
        EventParticipant participant = EventParticipant.builder()
                .id(30L)
                .event(event)
                .account(account)
                .status(ParticipantStatus.JOINED)
                .build();
        participant.beginConsent(ParticipantStatus.JOINED, NOW);

        when(accountRepository.findById(20L)).thenReturn(Optional.of(account));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
                .thenReturn(Optional.of(participant));

        assertThatThrownBy(() -> service.submitResponses(20L, 10L, List.of(), null, null))
                .isInstanceOf(ConsentDeadlineExpiredException.class);
        assertThat(participant.getStatus()).isEqualTo(ParticipantStatus.CANCELLED);
        assertThat(participant.getCancellationReason()).isEqualTo("CONSENT_DEADLINE_EXPIRED");
        verify(participantRepository).save(participant);
    }

    @Test
    void independentTextAndInformationItemsSubmitInOneTransaction() {
        Account account = Account.builder().id(20L).build();
        Event event = Event.builder().id(10L).build();
        EventParticipant participant = EventParticipant.builder()
                .id(30L)
                .event(event)
                .account(account)
                .status(ParticipantStatus.JOINED)
                .build();
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10));
        EventConsentItem emergencyContact = consentItem(1L, true, 0, "a".repeat(64), ConsentResponseType.PHONE);
        EventConsentItem email = consentItem(2L, true, 1, "b".repeat(64), ConsentResponseType.EMAIL);
        EventConsentItem medication = consentItem(3L, false, 2, "c".repeat(64), ConsentResponseType.TEXTAREA);
        EventConsentItem notice = consentItem(4L, false, 3, "d".repeat(64), ConsentResponseType.INFORMATION);

        when(accountRepository.findById(20L)).thenReturn(Optional.of(account));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
                .thenReturn(Optional.of(participant));
        when(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
                .thenReturn(List.of(emergencyContact, email, medication, notice));
        when(participantConsentRepository.findByParticipantIdOrderByConsentItemDisplayOrderAsc(30L))
                .thenReturn(List.of());

        service.submitResponses(
                20L,
                10L,
                List.of(
                        new EventConsentService.ConsentResponseCommand(1L, 1, "a".repeat(64), null, " 010-1234-5678 "),
                        new EventConsentService.ConsentResponseCommand(2L, 1, "b".repeat(64), null, "person@example.com"),
                        new EventConsentService.ConsentResponseCommand(3L, 1, "c".repeat(64), null, null),
                        new EventConsentService.ConsentResponseCommand(4L, 1, "d".repeat(64), null, null)
                ),
                null,
                null
        );

        ArgumentCaptor<EventParticipantConsent> responseCaptor =
                ArgumentCaptor.forClass(EventParticipantConsent.class);
        verify(participantConsentRepository, org.mockito.Mockito.times(4)).save(responseCaptor.capture());
        assertThat(responseCaptor.getAllValues())
                .extracting(EventParticipantConsent::getResponseText)
                .containsExactly("010-1234-5678", "person@example.com", null, null);
    }

    @Test
    void malformedValidatedFieldDoesNotCompleteRegistration() {
        Account account = Account.builder().id(20L).build();
        Event event = Event.builder().id(10L).build();
        EventParticipant participant = EventParticipant.builder()
                .id(30L)
                .event(event)
                .account(account)
                .status(ParticipantStatus.JOINED)
                .build();
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10));
        EventConsentItem email = consentItem(1L, true, 0, "a".repeat(64), ConsentResponseType.EMAIL);

        when(accountRepository.findById(20L)).thenReturn(Optional.of(account));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
                .thenReturn(Optional.of(participant));
        when(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
                .thenReturn(List.of(email));

        assertThatThrownBy(() -> service.submitResponses(
                20L,
                10L,
                List.of(new EventConsentService.ConsentResponseCommand(
                        1L,
                        1,
                        "a".repeat(64),
                        null,
                        "not-an-email"
                )),
                null,
                null
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("email address");
        assertThat(participant.getStatus()).isEqualTo(ParticipantStatus.CONSENT_PENDING);
    }

    @Test
    void healthInformationRequiresSeparateSensitiveInformationConsent() {
        Account account = Account.builder().id(20L).build();
        Event event = Event.builder().id(10L).build();
        EventParticipant participant = EventParticipant.builder()
                .id(30L)
                .event(event)
                .account(account)
                .status(ParticipantStatus.JOINED)
                .build();
        participant.beginConsent(ParticipantStatus.JOINED, NOW.plusMinutes(10));
        EventConsentItem sensitiveConsent = EventConsentItem.builder()
                .id(1L)
                .category(ConsentCategory.SENSITIVE_INFORMATION)
                .title("Sensitive information consent")
                .content("Purpose and retention")
                .contentHash("a".repeat(64))
                .responseType(ConsentResponseType.CHECKBOX)
                .required(false)
                .displayOrder(0)
                .documentVersion(1)
                .build();
        EventConsentItem medication = EventConsentItem.builder()
                .id(2L)
                .category(ConsentCategory.MEDICATION_INFORMATION)
                .title("Medication")
                .content("Medication details")
                .contentHash("b".repeat(64))
                .responseType(ConsentResponseType.TEXTAREA)
                .required(false)
                .displayOrder(1)
                .documentVersion(1)
                .build();

        when(accountRepository.findById(20L)).thenReturn(Optional.of(account));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.findByEventIdAndAccountIdForUpdate(10L, 20L))
                .thenReturn(Optional.of(participant));
        when(consentItemRepository.findByEventIdOrderByDisplayOrderAscIdAsc(10L))
                .thenReturn(List.of(sensitiveConsent, medication));

        assertThatThrownBy(() -> service.submitResponses(
                20L,
                10L,
                List.of(
                        new EventConsentService.ConsentResponseCommand(1L, 1, "a".repeat(64), false, null),
                        new EventConsentService.ConsentResponseCommand(2L, 1, "b".repeat(64), null, "Carries an EpiPen")
                ),
                null,
                null
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Sensitive-information consent");
        assertThat(participant.getStatus()).isEqualTo(ParticipantStatus.CONSENT_PENDING);
    }

    private EventConsentItem consentItem(Long id, boolean required, int displayOrder, String hash) {
        return consentItem(id, required, displayOrder, hash, ConsentResponseType.CHECKBOX);
    }

    private EventConsentItem consentItem(
            Long id,
            boolean required,
            int displayOrder,
            String hash,
            ConsentResponseType responseType
    ) {
        return EventConsentItem.builder()
                .id(id)
                .category(ConsentCategory.OTHER)
                .title("Consent " + id)
                .content("Content " + id)
                .contentHash(hash)
                .responseType(responseType)
                .required(required)
                .displayOrder(displayOrder)
                .documentVersion(1)
                .build();
    }
}
