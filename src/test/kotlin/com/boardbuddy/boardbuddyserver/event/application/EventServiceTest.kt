package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventAllowedCrewRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.kotlin.mock
import org.mockito.Mock
import org.mockito.Mockito.lenient
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Optional

/** Fast retry/state-transition scenarios. Database locking is tested separately, not by these mocks. */
@ExtendWith(MockitoExtension::class)
class EventServiceTest {
    @Mock lateinit var collaboration: EventCrewCollaborationService
    @Mock lateinit var accounts: AccountRepository
    @Mock lateinit var crewMemberships: CrewMembershipRepository
    @Mock lateinit var organizers: OrganizerGroupService
    @Mock lateinit var events: EventRepository
    @Mock lateinit var participants: EventParticipantRepository
    @Mock lateinit var allowedCrews: EventAllowedCrewRepository
    @Mock lateinit var consents: EventParticipantConsentRepository
    @Mock lateinit var consentService: EventConsentService

    private val clock = Clock.fixed(Instant.parse("2026-10-09T00:00:00Z"), ZoneId.of("Asia/Seoul"))
    private val now = LocalDateTime.now(clock)
    private lateinit var service: EventService
    private lateinit var account: Account
    private lateinit var event: Event
    private var existing: EventParticipant? = null
    private var occupied = 0L

    @BeforeEach
    fun setup() {
        account = Account(id = 1L, status = AccountStatus.ACTIVE)
        event = Event(
            id = 10L, title = "Release rehearsal", startsAt = now.plusDays(1), capacity = 1,
            createdByUserId = 2L, organizerGroup = EventOrganizerGroup(id = 20L, name = "Hosts"),
            visibilityType = VisibilityType.PUBLIC, joinPolicy = JoinPolicy.INSTANT,
            status = EventStatus.OPEN, kusbfAssociated = false
        )
        existing = null
        occupied = 0L
        service = EventService(clock, accounts, crewMemberships, organizers, events, participants, allowedCrews,
            consents, consentService, collaboration, mock(), mock(), mock())
        whenever(accounts.findById(1L)).thenReturn(Optional.of(account))
        whenever(events.findByIdForUpdate(10L)).thenReturn(Optional.of(event))
        // A fixture models different branches; not every scenario needs every repository operation.
        lenient().`when`(participants.findByEventIdAndAccountId(10L, 1L)).thenAnswer { Optional.ofNullable(existing) }
        lenient().`when`(participants.countCapacityOccupyingByEventId(10L)).thenAnswer { occupied }
        lenient().`when`(participants.save(any<EventParticipant>())).thenAnswer { invocation ->
            invocation.getArgument<EventParticipant>(0).also { it.id = it.id ?: 100L; existing = it }
        }
    }

    private fun participant(status: ParticipantStatus) = EventParticipant(
        id = 100L, event = event, account = account, status = status, joinedAt = now.minusMinutes(1)
    ).also { existing = it }

    private fun fillCrewLimit() {
        event.crewMemberLimit = 1
        val crew = CoreCrew(id = 30L, name = "Crew", dailyCapacity = 10, capacityLimited = true,
            reservationPeriodLimitDays = 7, crewPin = "1234", crewPinHash = "test-only")
        val membership = CrewMembership(account = account, crew = crew, role = CrewRole.CREW_MEMBER,
            status = CrewMembershipStatus.ACTIVE, joinedAt = now)
        lenient().`when`(crewMemberships.findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(membership))
        lenient().`when`(participants.countJoinedByEventIdAndCrewId(10L, 30L, ParticipantStatus.JOINED))
            .thenReturn(1L)
    }

    @Test
    @DisplayName("EV-R01: retrying a successful join at the crew limit returns the same paid participation")
    fun joinedRetryDoesNotCompeteWithItsOwnCrewSlotOrResetPayment() {
        val joined = participant(ParticipantStatus.JOINED).also { it.paymentStatus = PaymentStatus.PAID }
        occupied = 1
        fillCrewLimit()

        assertThat(service.joinEvent(1L, 10L)).isSameAs(joined)
        assertThat(joined.paymentStatus).isEqualTo(PaymentStatus.PAID)
        verify(participants, never()).save(any<EventParticipant>())
    }

    @Test
    @DisplayName("EV-R02: retrying a held consent application neither resets its deadline nor consumes another slot")
    fun consentRetryDoesNotCompeteWithItsOwnCrewSlotOrResetDeadline() {
        val pending = participant(ParticipantStatus.JOINED)
        pending.beginConsent(ParticipantStatus.JOINED, now.plusMinutes(10))
        occupied = 1
        fillCrewLimit()

        assertThat(service.joinEvent(1L, 10L)).isSameAs(pending)
        assertThat(pending.consentDueAt).isEqualTo(now.plusMinutes(10))
        verify(consentService, never()).prepareForConsent(any(), any(), any())
    }

    @Test
    @DisplayName("EV-R03: retrying a pending approval remains pending even when another member fills the event")
    fun pendingApprovalRetryRemainsIdempotentAtCapacity() {
        event.joinPolicy = JoinPolicy.APPROVAL_REQUIRED
        val pending = participant(ParticipantStatus.PENDING)
        occupied = 1

        assertThat(service.joinEvent(1L, 10L)).isSameAs(pending)
        assertThat(pending.status).isEqualTo(ParticipantStatus.PENDING)
    }

    @Test
    @DisplayName("EV-R04: retrying an accepted invitation does not require a second invitation")
    fun acceptedInvitationRetryReturnsExistingParticipation() {
        event.joinPolicy = JoinPolicy.INVITE_ONLY
        val joined = participant(ParticipantStatus.JOINED)
        occupied = 1

        assertThat(service.joinEvent(1L, 10L)).isSameAs(joined)
        verify(participants, never()).findByEventIdAndAccountIdAndStatus(10L, 1L, ParticipantStatus.PENDING)
    }

    @Test
    @DisplayName("EV-R05: a pending invitation still transitions into joined rather than remaining pending")
    fun invitationAcceptanceIsNotMistakenForAnApprovalRetry() {
        event.joinPolicy = JoinPolicy.INVITE_ONLY
        val invitation = participant(ParticipantStatus.PENDING)
        whenever(participants.findByEventIdAndAccountIdAndStatus(10L, 1L, ParticipantStatus.PENDING))
            .thenReturn(Optional.of(invitation))

        assertThat(service.joinEvent(1L, 10L).status).isEqualTo(ParticipantStatus.JOINED)
    }

    @Test
    @DisplayName("EV-R06: cancelled participation can be reused without stale cancellation metadata")
    fun rejoinClearsCancellationMetadataWithoutCreatingAnotherRow() {
        val cancelled = participant(ParticipantStatus.CANCELLED).also {
            it.cancelledAt = now.minusMinutes(1)
            it.cancellationReason = "PARTICIPANT_REQUEST"
        }

        assertThat(service.joinEvent(1L, 10L)).isSameAs(cancelled)
        assertThat(cancelled.status).isEqualTo(ParticipantStatus.JOINED)
        assertThat(cancelled.cancelledAt).isNull()
        assertThat(cancelled.cancellationReason).isNull()
        assertThat(cancelled.id).isEqualTo(100L)
    }

    @Test
    @DisplayName("EV-R07: new applicants cannot join a full event")
    fun newApplicantCannotOversellCapacity() {
        occupied = 1
        assertThatThrownBy { service.joinEvent(1L, 10L) }
            .isInstanceOf(IllegalStateException::class.java).hasMessage("Event capacity exceeded")
        verify(participants, never()).save(any<EventParticipant>())
    }

    @Test
    fun incompleteSignupCannotUseItsTemporaryAccessTokenToJoinAnEvent() {
        account.status = AccountStatus.PENDING_PROFILE
        org.mockito.Mockito.reset(events)
        assertThatThrownBy { service.joinEvent(1L, 10L) }
            .isInstanceOf(ForbiddenException::class.java).hasMessageContaining("Complete your profile")
        verify(events, never()).findByIdForUpdate(any())
        verify(participants, never()).save(any<EventParticipant>())
    }

    @Test
    @DisplayName("EV-R08: removal is not a cancellable/rejoinable invitation")
    fun removedApplicantCannotRejoin() {
        participant(ParticipantStatus.REMOVED)
        whenever(participants.existsByEventIdAndAccountIdAndStatus(10L, 1L, ParticipantStatus.REMOVED))
            .thenReturn(true)
        assertThatThrownBy { service.joinEvent(1L, 10L) }
            .isInstanceOf(ForbiddenException::class.java).hasMessage("You have been removed from this event")
    }
}
