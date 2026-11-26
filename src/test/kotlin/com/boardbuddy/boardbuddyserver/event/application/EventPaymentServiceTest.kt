package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.kotlin.mock
import org.mockito.Mock
import org.mockito.Mockito.`when`
import org.mockito.junit.jupiter.MockitoExtension
import java.math.BigDecimal
import java.time.LocalDateTime
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class EventPaymentServiceTest {

    @Mock lateinit var collaboration: EventCrewCollaborationService
    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var eventRepository: EventRepository
    @Mock lateinit var participantRepository: EventParticipantRepository
    @Mock lateinit var organizerGroupService: OrganizerGroupService

    private lateinit var service: EventPaymentService

    @BeforeEach
    fun setUp() {
        service = EventPaymentService(
            accountRepository,
            eventRepository,
            participantRepository,
            organizerGroupService,
            collaboration,
            mock()
        )
    }

    @Test
    fun managerCanConfigureBankTransferDetailsBeforeRegistrationStarts() {
        val manager = Account(id = 1L, isPlatformAdmin = true)
        val event = Event(
            id = 10L,
            title = "Test",
            startsAt = LocalDateTime.of(2026, 8, 1, 10, 0),
            capacity = 10,
            createdByUserId = 1L,
            organizerGroup = EventOrganizerGroup(id = 20L, name = "Group"),
            visibilityType = com.boardbuddy.boardbuddyserver.event.domain.VisibilityType.PUBLIC,
            joinPolicy = com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy.INSTANT
        )
        `when`(accountRepository.findById(1L)).thenReturn(Optional.of(manager))
        `when`(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(event))
        `when`(participantRepository.existsByEventId(10L)).thenReturn(false)
        `when`(eventRepository.save(event)).thenReturn(event)

        val result = service.configure(
            1L,
            10L,
            EventPaymentService.PaymentPolicyCommand(
                true,
                BigDecimal("15000"),
                "krw",
                " 신한은행 ",
                "110-123-456789",
                "보드버디",
                LocalDateTime.of(2026, 7, 31, 18, 0),
                "신청자 이름으로 입금해 주세요.",
                "행사 3일 전까지 전액 환불"
            )
        )

        assertThat(result.isPaymentRequired()).isTrue()
        assertThat(result.participationFee).isEqualByComparingTo("15000")
        assertThat(result.paymentCurrency).isEqualTo("KRW")
        assertThat(result.bankName).isEqualTo("신한은행")
        assertThat(result.paymentInstructions).contains("신청자 이름")
    }

    @Test
    fun paymentPolicyCannotBeAddedRetroactively() {
        val manager = Account(id = 1L, isPlatformAdmin = true)
        val event = Event(
            id = 10L,
            title = "Test",
            startsAt = LocalDateTime.now().plusDays(1),
            capacity = 10,
            createdByUserId = 1L,
            organizerGroup = EventOrganizerGroup(id = 20L, name = "Group"),
            visibilityType = com.boardbuddy.boardbuddyserver.event.domain.VisibilityType.PUBLIC,
            joinPolicy = com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy.INSTANT
        )
        `when`(accountRepository.findById(1L)).thenReturn(Optional.of(manager))
        `when`(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(event))
        `when`(participantRepository.existsByEventId(10L)).thenReturn(true)

        assertThatThrownBy {
            service.configure(
                1L,
                10L,
                EventPaymentService.PaymentPolicyCommand(
                    false, null, null, null, null, null, null, null, null
                )
            )
        }.isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("after an event has participants")
    }

    @Test
    fun managerCanConfigureStandaloneCancellationPolicyBeforeParticipantsJoin() {
        val manager = Account(id = 1L, isPlatformAdmin = true)
        val event = Event(
            id = 10L,
            title = "Test",
            startsAt = LocalDateTime.now().plusDays(1),
            capacity = 10,
            createdByUserId = 1L,
            organizerGroup = EventOrganizerGroup(id = 20L, name = "Group"),
            visibilityType = com.boardbuddy.boardbuddyserver.event.domain.VisibilityType.PUBLIC,
            joinPolicy = com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy.INSTANT
        )
        `when`(accountRepository.findById(1L)).thenReturn(Optional.of(manager))
        `when`(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(event))
        `when`(participantRepository.existsByEventId(10L)).thenReturn(false)
        `when`(eventRepository.save(event)).thenReturn(event)

        val result = service.configureRefundPolicy(
            1L,
            10L,
            "  행사 7일 전까지 취소하면 전액 환불됩니다.  "
        )

        assertThat(result.refundPolicy).isEqualTo("행사 7일 전까지 취소하면 전액 환불됩니다.")
    }

    @Test
    fun disablingPaymentDoesNotDeleteStandaloneCancellationPolicy() {
        val manager = Account(id = 1L, isPlatformAdmin = true)
        val event = Event(
            id = 10L,
            title = "Test",
            startsAt = LocalDateTime.now().plusDays(1),
            capacity = 10,
            createdByUserId = 1L,
            organizerGroup = EventOrganizerGroup(id = 20L, name = "Group"),
            refundPolicy = "기존 취소 정책",
            visibilityType = com.boardbuddy.boardbuddyserver.event.domain.VisibilityType.PUBLIC,
            joinPolicy = com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy.INSTANT
        )
        `when`(accountRepository.findById(1L)).thenReturn(Optional.of(manager))
        `when`(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(event))
        `when`(participantRepository.existsByEventId(10L)).thenReturn(false)
        `when`(eventRepository.save(event)).thenReturn(event)

        val result = service.configure(
            1L,
            10L,
            EventPaymentService.PaymentPolicyCommand(
                false, null, null, null, null, null, null, null, null
            )
        )

        assertThat(result.isPaymentRequired()).isFalse()
        assertThat(result.refundPolicy).isEqualTo("기존 취소 정책")
    }

    @Test
    fun cancellationPolicyCannotChangeAfterParticipantsJoin() {
        val manager = Account(id = 1L, isPlatformAdmin = true)
        val event = Event(
            id = 10L,
            title = "Test",
            startsAt = LocalDateTime.now().plusDays(1),
            capacity = 10,
            createdByUserId = 1L,
            organizerGroup = EventOrganizerGroup(id = 20L, name = "Group"),
            visibilityType = com.boardbuddy.boardbuddyserver.event.domain.VisibilityType.PUBLIC,
            joinPolicy = com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy.INSTANT
        )
        `when`(accountRepository.findById(1L)).thenReturn(Optional.of(manager))
        `when`(eventRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(event))
        `when`(participantRepository.existsByEventId(10L)).thenReturn(true)

        assertThatThrownBy { service.configureRefundPolicy(1L, 10L, "새 취소 정책") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("after an event has participants")
    }

    @Test
    fun bankAccountIsNotExposedBeforeJoining() {
        val account = Account(id = 1L)
        val event = Event(
            id = 10L,
            title = "Test",
            startsAt = LocalDateTime.now().plusDays(1),
            capacity = 10,
            createdByUserId = 2L,
            organizerGroup = EventOrganizerGroup(id = 20L, name = "Organizer"),
            visibilityType = com.boardbuddy.boardbuddyserver.event.domain.VisibilityType.PUBLIC,
            joinPolicy = com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy.INSTANT
        )
        `when`(accountRepository.findById(1L)).thenReturn(Optional.of(account))
        `when`(eventRepository.findById(10L)).thenReturn(Optional.of(event))
        `when`(
            participantRepository.existsByEventIdAndAccountIdAndStatus(
                10L,
                1L,
                ParticipantStatus.JOINED
            )
        ).thenReturn(false)

        assertThatThrownBy { service.getParticipantPaymentInfo(1L, 10L) }
            .isInstanceOf(ForbiddenException::class.java)
    }
}
