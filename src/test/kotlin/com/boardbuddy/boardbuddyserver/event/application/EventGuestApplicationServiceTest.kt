package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.application.SignupPolicyService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.event.application.EventGuestApplicationService.ApplicationCommand
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestApplication
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestApplicationState
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestLink
import com.boardbuddy.boardbuddyserver.event.domain.EventGuestPhoneChallenge
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus.*
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationRepository.RosterEntry
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestApplicationStateRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.http.HttpStatus
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.web.server.ResponseStatusException
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Optional

class EventGuestApplicationServiceTest {
    private val verification: EventGuestVerificationService = mock()
    private val guests: EventGuestApplicationRepository = mock()
    private val states: EventGuestApplicationStateRepository = mock()
    private val events: EventRepository = mock()
    private val members: EventParticipantRepository = mock()
    private val phones: VerifiedPhoneIdentityRepository = mock()
    private val phoneHash: EventGuestPhoneHash = mock()
    private val eventService: EventService = mock()
    private val clock = Clock.fixed(Instant.parse("2035-01-01T00:00:00Z"), ZoneId.of("Asia/Seoul"))
    private val service = EventGuestApplicationService(verification, guests, states, events, members, phones, phoneHash, eventService, clock, mock<SignupPolicyService>())

    private val now = LocalDateTime.now(clock)
    private val event = Event(id = 42, title = "Guest event", startsAt = now.plusHours(1), capacity = 2,
        createdByUserId = 1, organizerGroup = EventOrganizerGroup(id = 5, name = "Hosts"),
        visibilityType = VisibilityType.LINK_ONLY, joinPolicy = JoinPolicy.APPROVAL_REQUIRED, status = EventStatus.OPEN)
    private val link = EventGuestLink(42, 3, "link digest", now, event.startsAt, "Preferred game?")
    private val command = ApplicationCommand("link", "proof", "010-0000-0016",
        " Guest ", " Example School ", " Test Crew ", " Co-op ", 1)
    private val application = EventGuestApplication(42, 7, 3, "fingerprint", "Guest", "Example School", "Test Crew", "Co-op", 1)
    private var state = state(PENDING, 1)

    @BeforeEach
    fun setUp() {
        ReflectionTestUtils.setField(application, "publicCode", "EG-01234567")
        whenever(verification.applicationLink("link")).thenReturn(link to event)
        whenever(verification.verifiedProof("proof")).thenReturn(proof())
        whenever(phoneHash.lookup("+821000000016")).thenReturn("fingerprint")
        whenever(events.findById(42)).thenReturn(Optional.of(event))
        whenever(events.findByIdForUpdate(42)).thenReturn(Optional.of(event))
        whenever(guests.findByPublicCode("EG-01234567")).thenReturn(application)
        whenever(guests.rosterEntry(42, 7)).thenAnswer { entry() }
        whenever(states.save(any<EventGuestApplicationState>())).thenAnswer {
            it.getArgument<EventGuestApplicationState>(0).also { saved -> state = saved }
        }
    }

    @Test
    fun applicationRecordsNormalizedAnswersAndInitialStateThenReplaysTheSameReceipt() {
        whenever(guests.lastNumber(42)).thenReturn(6)
        whenever(guests.saveAndFlush(any<EventGuestApplication>())).thenReturn(application)
        val view = service.apply(command)
        assertThat(view.receiptCode).isEqualTo("EG-01234567")
        assertThat(view.status).isEqualTo(PENDING)
        assertThat(view.maskedPhone).isEqualTo("***-****-0016")
        assertThat(view.question).isEqualTo(link.optionalQuestion)
        assertThat(view.canApprove).isTrue()
        val saved = argumentCaptor<EventGuestApplication>()
        verify(guests).saveAndFlush(saved.capture())
        assertThat(saved.firstValue.applicationNumber).isEqualTo(7L)
        assertThat(saved.firstValue.name).isEqualTo("Guest")
        assertThat(saved.firstValue.school).isEqualTo("Example School")
        assertThat(saved.firstValue.crew).isEqualTo("Test Crew")
        assertThat(saved.firstValue.answer).isEqualTo("Co-op")
        whenever(guests.findByEventIdAndPhoneFingerprint(42, "fingerprint")).thenReturn(application)
        assertThat(service.apply(command.copy(name = "Changed retry"))).isEqualTo(view)
        verify(states).save(any<EventGuestApplicationState>())
        assertThat(state.revision).isEqualTo(1L)
    }

    @Test
    fun instantAndUnlimitedApplicationCanOmitTheOptionalAnswer() {
        event.joinPolicy = JoinPolicy.INSTANT
        event.capacityLimited = false
        whenever(guests.saveAndFlush(any<EventGuestApplication>())).thenReturn(application)
        assertThat(service.apply(command.copy(answer = "  ")).status).isEqualTo(JOINED)
        val saved = argumentCaptor<EventGuestApplication>()
        verify(guests).saveAndFlush(saved.capture())
        assertThat(saved.firstValue.applicationNumber).isEqualTo(1L)
        assertThat(saved.firstValue.answer).isNull()
    }

    @Test
    fun applicationRequiresTheCorrectScopePhoneAndCurrentConsentBeforeAnyWrite() {
        listOf(proof(eventId = 44), proof(linkRevision = 2), proof(applicationNumber = 7), proof(fingerprint = "other"))
            .forEach { challenge ->
                whenever(verification.verifiedProof("proof")).thenReturn(challenge)
                assertThrows<ForbiddenException> { service.apply(command) }
            }
        whenever(verification.verifiedProof("proof")).thenReturn(proof())
        assertThrows<IllegalArgumentException> { service.apply(command.copy(privacyVersion = 0)) }
        assertThrows<IllegalArgumentException> { service.apply(command.copy(name = "  ")) }
        whenever(verification.applicationLink("link")).thenReturn(EventGuestLink(42, 3, "link", now, event.startsAt, null) to event)
        assertThrows<IllegalArgumentException> { service.apply(command) }
        verifyNoInteractions(states)
    }

    @Test
    fun applicationRejectsExistingMemberRegistrationAndExhaustedCapacity() {
        val account = Account(id = 21)
        whenever(phones.findByNormalizedPhoneNumber("+821000000016"))
            .thenReturn(Optional.of(VerifiedPhoneIdentity(account = account, normalizedPhoneNumber = "+821000000016", verifiedAt = now)))
        whenever(members.existsByEventIdAndAccountIdAndStatusIn(eq(42L), eq(21L), any())).thenReturn(true)
        assertThat(assertThrows<ResponseStatusException> { service.apply(command) }.statusCode).isEqualTo(HttpStatus.CONFLICT)
        whenever(members.existsByEventIdAndAccountIdAndStatusIn(eq(42L), eq(21L), any())).thenReturn(false)
        whenever(eventService.getJoinedCount(42)).thenReturn(2)
        assertThat(assertThrows<ResponseStatusException> { service.apply(command) }.message).contains("Event capacity exceeded")
        verifyNoInteractions(states)
    }

    @Test
    fun receiptProofIsScopedToItsApplicationAndCancellationAppendsOnlyOnce() {
        assertThrows<ForbiddenException> { service.lookup("EG-01234567", "proof", null) }
        assertThat(service.lookup("eg-01234567 ", "proof", "link").canCancel).isTrue()
        whenever(verification.verifiedProof("proof")).thenReturn(proof(applicationNumber = 8))
        assertThrows<ForbiddenException> { service.lookup("EG-01234567", "proof", null) }
        whenever(verification.verifiedProof("proof")).thenReturn(proof(applicationNumber = 7, linkRevision = null))
        assertThrows<ForbiddenException> { service.lookup("EG-01234567", "proof", "link") }
        assertThat(service.cancel("eg-01234567", "proof", null).status).isEqualTo(CANCELLED)
        assertThat(service.cancel("EG-01234567", "proof", null).canCancel).isFalse()
        verify(states).save(any<EventGuestApplicationState>())
        assertThat(state.revision).isEqualTo(2L)
        assertThat(state.changedByAccountId).isNull()
    }

    @Test
    fun approvalTracksTheManagerAndManagerRetriesRemainIdempotent() {
        assertThat(service.updateStatus(21, 42, "EG-01234567", JOINED).status).isEqualTo(JOINED)
        assertThat(state.changedByAccountId).isEqualTo(21L)
        assertThat(service.updateStatus(21, 42, "EG-01234567", JOINED).canApprove).isFalse()
        verify(states).save(any<EventGuestApplicationState>())
        assertThat(service.updateStatus(21, 42, "EG-01234567", REMOVED).status).isEqualTo(REMOVED)
        assertThat(state.revision).isEqualTo(3L)
        assertThrows<IllegalStateException> { service.updateStatus(21, 42, "EG-01234567", JOINED) }
        assertThrows<ResourceNotFoundException> { service.updateStatus(21, 42, "EG-87654321", JOINED) }
    }

    @Test
    fun cancelledEventPreventsStatusChangesAndRosterRedactsPurgedDetails() {
        assertThrows<IllegalArgumentException> { service.updateStatus(21, 42, "EG-01234567", CANCELLED) }
        event.status = EventStatus.CANCELLED
        assertThrows<IllegalStateException> { service.updateStatus(21, 42, "EG-01234567", JOINED) }
        assertThrows<ResponseStatusException> { service.cancel("EG-01234567", "proof", "link") }
        application.phoneFingerprint = null
        whenever(guests.roster(42)).thenReturn(listOf(entry(lastDigits = null)))
        val view = service.roster(21, 42).single()
        assertThat(view.eventCancelled).isTrue()
        assertThat(view.canApprove).isFalse()
        assertThat(view.canCancel).isFalse()
        assertThat(view.question).isNull()
        assertThat(view.maskedPhone).isNull()
        verifyNoInteractions(states)
    }

    private fun state(status: ParticipantStatus, revision: Long) = EventGuestApplicationState(42, 7, revision, status, now, null)

    private fun entry(lastDigits: String? = "0016") = object : RosterEntry {
        override val application = this@EventGuestApplicationServiceTest.application
        override val state = this@EventGuestApplicationServiceTest.state
        override val appliedAt = now
        override val lastDigits = lastDigits
        override val question = link.optionalQuestion
    }

    private fun proof(eventId: Long = 42, linkRevision: Long? = 3, applicationNumber: Long? = null,
                      fingerprint: String = "fingerprint") =
        EventGuestPhoneChallenge("challenge", eventId, linkRevision, applicationNumber, fingerprint, null, now, now.plusMinutes(5))
}
