package com.boardbuddy.boardbuddyserver.event.application;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException;
import com.boardbuddy.boardbuddyserver.event.domain.Event;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository;
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventPaymentServiceTest {

    @Mock AccountRepository accountRepository;
    @Mock EventRepository eventRepository;
    @Mock EventParticipantRepository participantRepository;
    @Mock OrganizerGroupService organizerGroupService;

    private EventPaymentService service;

    @BeforeEach
    void setUp() {
        service = new EventPaymentService(
                accountRepository,
                eventRepository,
                participantRepository,
                organizerGroupService
        );
    }

    @Test
    void managerCanConfigureBankTransferDetailsBeforeRegistrationStarts() {
        Account manager = Account.builder().id(1L).isPlatformAdmin(true).build();
        Event event = Event.builder()
                .id(10L)
                .startsAt(LocalDateTime.of(2026, 8, 1, 10, 0))
                .build();
        when(accountRepository.findById(1L)).thenReturn(Optional.of(manager));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.existsByEventId(10L)).thenReturn(false);
        when(eventRepository.save(event)).thenReturn(event);

        Event result = service.configure(
                1L,
                10L,
                new EventPaymentService.PaymentPolicyCommand(
                        true,
                        new BigDecimal("15000"),
                        "krw",
                        " 신한은행 ",
                        "110-123-456789",
                        "보드버디",
                        LocalDateTime.of(2026, 7, 31, 18, 0),
                        "신청자 이름으로 입금해 주세요.",
                        "행사 3일 전까지 전액 환불"
                )
        );

        assertThat(result.isPaymentRequired()).isTrue();
        assertThat(result.getParticipationFee()).isEqualByComparingTo("15000");
        assertThat(result.getPaymentCurrency()).isEqualTo("KRW");
        assertThat(result.getBankName()).isEqualTo("신한은행");
        assertThat(result.getPaymentInstructions()).contains("신청자 이름");
    }

    @Test
    void paymentPolicyCannotBeAddedRetroactively() {
        Account manager = Account.builder().id(1L).isPlatformAdmin(true).build();
        Event event = Event.builder().id(10L).build();
        when(accountRepository.findById(1L)).thenReturn(Optional.of(manager));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.existsByEventId(10L)).thenReturn(true);

        assertThatThrownBy(() -> service.configure(
                1L,
                10L,
                new EventPaymentService.PaymentPolicyCommand(
                        false, null, null, null, null, null, null, null, null
                )
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("after an event has participants");
    }

    @Test
    void managerCanConfigureStandaloneCancellationPolicyBeforeParticipantsJoin() {
        Account manager = Account.builder().id(1L).isPlatformAdmin(true).build();
        Event event = Event.builder().id(10L).build();
        when(accountRepository.findById(1L)).thenReturn(Optional.of(manager));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.existsByEventId(10L)).thenReturn(false);
        when(eventRepository.save(event)).thenReturn(event);

        Event result = service.configureRefundPolicy(
                1L,
                10L,
                "  행사 7일 전까지 취소하면 전액 환불됩니다.  "
        );

        assertThat(result.getRefundPolicy()).isEqualTo("행사 7일 전까지 취소하면 전액 환불됩니다.");
    }

    @Test
    void disablingPaymentDoesNotDeleteStandaloneCancellationPolicy() {
        Account manager = Account.builder().id(1L).isPlatformAdmin(true).build();
        Event event = Event.builder().id(10L).refundPolicy("기존 취소 정책").build();
        when(accountRepository.findById(1L)).thenReturn(Optional.of(manager));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.existsByEventId(10L)).thenReturn(false);
        when(eventRepository.save(event)).thenReturn(event);

        Event result = service.configure(
                1L,
                10L,
                new EventPaymentService.PaymentPolicyCommand(
                        false, null, null, null, null, null, null, null, null
                )
        );

        assertThat(result.isPaymentRequired()).isFalse();
        assertThat(result.getRefundPolicy()).isEqualTo("기존 취소 정책");
    }

    @Test
    void cancellationPolicyCannotChangeAfterParticipantsJoin() {
        Account manager = Account.builder().id(1L).isPlatformAdmin(true).build();
        Event event = Event.builder().id(10L).build();
        when(accountRepository.findById(1L)).thenReturn(Optional.of(manager));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.existsByEventId(10L)).thenReturn(true);

        assertThatThrownBy(() -> service.configureRefundPolicy(1L, 10L, "새 취소 정책"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("after an event has participants");
    }

    @Test
    void bankAccountIsNotExposedBeforeJoining() {
        Account account = Account.builder().id(1L).build();
        Event event = Event.builder()
                .id(10L)
                .organizerGroup(EventOrganizerGroup.builder().id(20L).name("Organizer").build())
                .build();
        when(accountRepository.findById(1L)).thenReturn(Optional.of(account));
        when(eventRepository.findById(10L)).thenReturn(Optional.of(event));
        when(participantRepository.existsByEventIdAndAccountIdAndStatus(
                10L,
                1L,
                com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus.JOINED
        )).thenReturn(false);

        assertThatThrownBy(() -> service.getParticipantPaymentInfo(1L, 10L))
                .isInstanceOf(ForbiddenException.class);
    }
}
