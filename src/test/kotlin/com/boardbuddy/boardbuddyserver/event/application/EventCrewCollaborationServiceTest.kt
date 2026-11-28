package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus.ACTIVE
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventCrewInvitation
import com.boardbuddy.boardbuddyserver.event.domain.EventCrewInvitationStatus.*
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.ManagerActionLog
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventCrewInvitationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.test.util.ReflectionTestUtils
import java.time.LocalDateTime
import java.util.Optional

class EventCrewCollaborationServiceTest {
    private val accounts: AccountRepository = mock()
    private val crews: CoreCrewRepository = mock()
    private val memberships: CrewMembershipRepository = mock()
    private val events: EventRepository = mock()
    private val invitations: EventCrewInvitationRepository = mock()
    private val actionLogs: ManagerActionLogRepository = mock()
    private val service = EventCrewCollaborationService(accounts, crews, memberships, events, invitations, actionLogs)

    private val hostManager = Account(id = 1)
    private val invitedManager = Account(id = 2)
    private val admin = Account(id = 3, isPlatformAdmin = true)
    private val host = crew(10, "Hosts")
    private val invited = crew(20, "Guests")
    private val inactive = crew(30, "Inactive", CrewStatus.INACTIVE)
    private val organizer = EventOrganizerGroup(id = 5, name = "Crew-hosted events").also {
        ReflectionTestUtils.setField(it, "publicCode", EventOrganizerGroup.CREW_HOSTED_CODE)
    }
    private val event = event(42)
    private val invite = EventCrewInvitation(id = 51, event = event, crew = invited)
    private val now = LocalDateTime.of(2032, 1, 1, 9, 0)

    @BeforeEach
    fun setUp() {
        listOf(hostManager, invitedManager, admin).forEach { whenever(accounts.findById(it.id!!)).thenReturn(Optional.of(it)) }
        listOf(host, invited, inactive).forEach { whenever(crews.findById(it.id!!)).thenReturn(Optional.of(it)) }
        whenever(events.findById(42)).thenReturn(Optional.of(event))
        whenever(events.findByIdForUpdate(42)).thenReturn(Optional.of(event))
        whenever(invitations.findById(51)).thenReturn(Optional.of(invite))
        whenever(memberships.findByAccountAndCrewAndStatus(hostManager, host, ACTIVE))
            .thenReturn(Optional.of(member(hostManager, host)))
        whenever(memberships.findByAccountAndCrewAndStatus(invitedManager, invited, ACTIVE))
            .thenReturn(Optional.of(member(invitedManager, invited, CrewRole.CREW_CAPTAIN)))
    }

    @Test
    fun currentCrewRoleAndAcceptedInvitationDetermineManagementIncludingSubevents() {
        assertThat(service.managesEvent(hostManager, event)).isTrue()
        assertThat(service.managesEvent(invitedManager, event)).isFalse()
        whenever(invitations.findByEventIdAndStatus(42, ACCEPTED)).thenReturn(invite)
        assertThat(service.managesEvent(invitedManager, event(43, event))).isTrue()
        whenever(memberships.findByAccountAndCrewAndStatus(invitedManager, invited, ACTIVE))
            .thenReturn(Optional.of(member(invitedManager, invited, CrewRole.CREW_MEMBER)))
        assertThat(service.managesEvent(invitedManager, event)).isFalse()
        assertThat(service.managesEvent(hostManager, event(44, hostCrew = null))).isFalse()
        assertThat(service.managesEvent(hostManager, event(45, group = EventOrganizerGroup(id = 9, name = "Legacy")))).isFalse()
        assertThat(service.managesCrew(hostManager, inactive)).isFalse()
    }

    @Test
    fun hostCrewMustBeActiveAndManagedByTheActorUnlessTheyAreAPlatformAdmin() {
        assertThat(service.requireHostCrew(hostManager, 10)).isSameAs(host)
        assertThat(service.requireHostCrew(admin, 20)).isSameAs(invited)
        assertThrows<ForbiddenException> { service.requireHostCrew(invitedManager, 10) }
        assertThrows<ResourceNotFoundException> { service.requireHostCrew(admin, 30) }
        assertThrows<ResourceNotFoundException> { service.requireHostCrew(admin, 99) }
    }

    @Test
    fun inviteWritesAnAuditEntryOnceAndReplaysExistingPendingInvitation() {
        whenever(invitations.save(any<EventCrewInvitation>())).thenReturn(invite)
        assertThat(service.invite(hostManager.id!!, 42, 20).status).isEqualTo(PENDING)
        whenever(invitations.findByEventIdAndCrewId(42, 20)).thenReturn(invite)
        assertThat(service.invite(hostManager.id!!, 42, 20).id).isEqualTo(51L)
        verify(invitations).save(any<EventCrewInvitation>())
        val log = argumentCaptor<ManagerActionLog>()
        verify(actionLogs).save(log.capture())
        assertThat(log.firstValue.actionType).isEqualTo("EVENT_CREW_INVITATION_PENDING")
    }

    @Test
    fun inviteRejectsInvalidHostTargetAndIncompatibleInvitationState() {
        assertThrows<ForbiddenException> { service.invite(invitedManager.id!!, 42, 20) }
        assertThrows<IllegalArgumentException> { service.invite(hostManager.id!!, 42, 10) }
        assertThrows<ResourceNotFoundException> { service.invite(hostManager.id!!, 42, 30) }
        whenever(invitations.findByEventIdAndStatus(42, PENDING)).thenReturn(invite)
        assertThrows<IllegalStateException> { service.invite(admin.id!!, 42, 20) }
        whenever(invitations.findByEventIdAndStatus(42, ACCEPTED)).thenReturn(invite)
        assertThrows<IllegalStateException> { service.invite(admin.id!!, 42, 20) }
        event.status = EventStatus.CANCELLED
        assertThrows<IllegalStateException> { service.invite(admin.id!!, 42, 20) }
        verifyNoInteractions(actionLogs)
    }

    @Test
    fun inviteReopensDeclinedCrewAndCancelDeletesPendingInvitation() {
        val declined = EventCrewInvitation(id = 51, event = event, crew = invited, status = DECLINED)
        whenever(invitations.findByEventIdAndCrewId(42, 20)).thenReturn(declined)
        whenever(invitations.save(declined)).thenReturn(declined)

        val reopened = service.invite(hostManager.id!!, 42, 20)
        assertThat(reopened.status).isEqualTo(PENDING)

        whenever(invitations.findById(51)).thenReturn(Optional.of(declined))
        assertThrows<ForbiddenException> { service.cancel(invitedManager.id!!, 42, 51) }
        service.cancel(hostManager.id!!, 42, 51)
        verify(invitations).delete(declined)
    }

    @Test
    fun respondRequiresTheInvitedManagerAndRecordsOnlyTheFirstResponse() {
        assertThrows<ResourceNotFoundException> { service.respond(invitedManager.id!!, 42, 99, true) }
        assertThrows<ForbiddenException> { service.respond(hostManager.id!!, 42, 51, true) }
        assertThat(service.respond(invitedManager.id!!, 42, 51, true).status).isEqualTo(ACCEPTED)
        assertThat(service.respond(invitedManager.id!!, 42, 51, true).status).isEqualTo(ACCEPTED)
        assertThrows<IllegalStateException> { service.respond(invitedManager.id!!, 42, 51, false) }
        verify(actionLogs).save(any<ManagerActionLog>())
    }

    @Test
    fun managersSeeTheirInvitationsWhileCancelledEventsAreExcludedFromTheirInbox() {
        whenever(invitations.findByEventIdOrderByIdDesc(42)).thenReturn(listOf(invite))
        assertThat(service.list(hostManager.id!!, 42).single().crewName).isEqualTo("Guests")
        assertThrows<ForbiddenException> { service.list(invitedManager.id!!, 42) }
        assertThrows<ResourceNotFoundException> { service.list(admin.id!!, 99) }
        assertThat(service.incoming(invitedManager.id!!)).isEmpty()
        whenever(memberships.findAllByAccountIdAndStatus(invitedManager.id!!, ACTIVE)).thenReturn(
            listOf(member(invitedManager, invited), member(invitedManager, inactive), member(invitedManager, host, CrewRole.CREW_MEMBER))
        )
        whenever(invitations.findByCrewIdInAndStatusOrderByIdDesc(listOf(20L), PENDING)).thenReturn(listOf(invite))
        assertThat(service.incoming(invitedManager.id!!).single().hostCrewName).isEqualTo("Hosts")
        event.status = EventStatus.CANCELLED
        assertThat(service.incoming(invitedManager.id!!)).isEmpty()
    }

    private fun event(
        id: Long,
        parent: Event? = null,
        hostCrew: CoreCrew? = host,
        group: EventOrganizerGroup = organizer
    ) = Event(id = id, title = "Test event", startsAt = LocalDateTime.of(2032, 1, 2, 9, 0),
        capacity = 10, createdByUserId = 1, organizerGroup = group, hostCrew = hostCrew, parentEvent = parent,
        visibilityType = VisibilityType.PUBLIC, joinPolicy = JoinPolicy.INSTANT)

    private fun crew(id: Long, name: String, status: CrewStatus = CrewStatus.ACTIVE) =
        CoreCrew(id = id, name = name, status = status, crewPin = "1234", crewPinHash = "synthetic")

    private fun member(account: Account, crew: CoreCrew, role: CrewRole = CrewRole.CREW_MANAGER) =
        CrewMembership(account = account, crew = crew, role = role, status = ACTIVE, joinedAt = now)
}
