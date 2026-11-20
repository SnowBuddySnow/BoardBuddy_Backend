package com.boardbuddy.boardbuddyserver.event.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupCrew
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInvitation
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import com.boardbuddy.boardbuddyserver.event.domain.OrganizerGroupInvitationStatus
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupCrewRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupInvitationRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.LocalDateTime
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class OrganizerGroupServiceTest {

    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var accountProfileRepository: AccountProfileRepository
    @Mock lateinit var crewMembershipRepository: CrewMembershipRepository
    @Mock lateinit var eventManagerAssignmentRepository: CrewEventManagerAssignmentRepository
    @Mock lateinit var groupRepository: EventOrganizerGroupRepository
    @Mock lateinit var membershipRepository: EventOrganizerGroupMembershipRepository
    @Mock lateinit var groupCrewRepository: EventOrganizerGroupCrewRepository
    @Mock lateinit var invitationRepository: EventOrganizerGroupInvitationRepository
    @Mock lateinit var developerAccess: SchoolManagementDeveloperAccess

    private lateinit var service: OrganizerGroupService

    private fun crew(id: Long, name: String) = CoreCrew(
        id = id,
        name = name,
        status = CrewStatus.ACTIVE,
        dailyCapacity = 20,
        capacityLimited = true,
        reservationPeriodLimitDays = 14,
        crewPinHash = "hash",
        crewPin = "1234"
    )

    private fun crewMembership(id: Long, crew: CoreCrew, account: Account, role: CrewRole, managerAccess: Boolean = true) =
        CrewMembership(
            id = id,
            crew = crew,
            account = account,
            role = role,
            managerAccess = managerAccess,
            status = CrewMembershipStatus.ACTIVE,
            joinedAt = LocalDateTime.of(2026, 10, 1, 10, 0)
        )

    @BeforeEach
    fun setUp() {
        service = OrganizerGroupService(
            accountRepository,
            accountProfileRepository,
            crewMembershipRepository,
            eventManagerAssignmentRepository,
            groupRepository,
            membershipRepository,
            groupCrewRepository,
            invitationRepository,
            developerAccess
        )
    }

    @Test
    fun createTrimmedGroupAddsCreatorAsOwnerAndRegistersCrew() {
        val captain = Account(id = 1L, status = AccountStatus.ACTIVE)
        val crew = crew(10L, "Alpha")
        val crewMembership = crewMembership(2L, crew, captain, CrewRole.CREW_CAPTAIN)

        whenever(accountRepository.findById(1L)).thenReturn(Optional.of(captain))
        whenever(crewMembershipRepository.findByAccountAndStatus(captain, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(crewMembership))
        whenever(groupRepository.save(any())).thenAnswer { invocation ->
            val group = invocation.getArgument<EventOrganizerGroup>(0)
            group.id = 100L
            group
        }

        val group = service.create(1L, "  Winter Union  ")

        assertThat(group.id).isEqualTo(100L)
        assertThat(group.name).isEqualTo("Winter Union")
        verify(membershipRepository).save(any<EventOrganizerGroupMembership>())
        verify(groupCrewRepository).save(any<EventOrganizerGroupCrew>())
    }

    @Test
    fun removeMemberPreventsRemovingLastOwnerUnlessPlatformAdminAndCleansUnusedCrew() {
        val owner = Account(id = 1L, status = AccountStatus.ACTIVE, isPlatformAdmin = false)
        val manager = Account(id = 2L, status = AccountStatus.ACTIVE, isPlatformAdmin = false)
        val ownerCrew = crew(10L, "Alpha")
        val managerCrew = crew(20L, "Beta")
        val group = EventOrganizerGroup(id = 100L, name = "Union")

        val ownerCrewMembership = crewMembership(1L, ownerCrew, owner, CrewRole.CREW_CAPTAIN)
        val ownerOrgMembership = EventOrganizerGroupMembership(
            id = 11L, eventOrganizerGroup = group, account = owner, crew = ownerCrew,
            role = EventOrganizerGroupRole.EVENT_GROUP_OWNER
        )
        val managerOrgMembership = EventOrganizerGroupMembership(
            id = 12L, eventOrganizerGroup = group, account = manager, crew = managerCrew,
            role = EventOrganizerGroupRole.EVENT_GROUP_MANAGER
        )

        whenever(accountRepository.findById(1L)).thenReturn(Optional.of(owner))
        whenever(membershipRepository.findByEventOrganizerGroupIdAndAccountId(100L, 1L))
            .thenReturn(Optional.of(ownerOrgMembership))
        whenever(membershipRepository.findByEventOrganizerGroupIdAndAccountId(100L, 2L))
            .thenReturn(Optional.of(managerOrgMembership))
        whenever(crewMembershipRepository.findByAccountAndStatus(owner, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(ownerCrewMembership))
        whenever(membershipRepository.findByEventOrganizerGroupId(100L))
            .thenReturn(listOf(ownerOrgMembership, managerOrgMembership))

        assertThatThrownBy { service.removeMember(1L, 100L, 1L) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("last event group owner")

        whenever(membershipRepository.existsByEventOrganizerGroupIdAndCrewId(100L, 20L)).thenReturn(false)

        service.removeMember(1L, 100L, 2L)

        verify(membershipRepository).delete(managerOrgMembership)
        verify(groupCrewRepository).deleteByEventOrganizerGroupIdAndCrewId(100L, 20L)
    }

    @Test
    fun transferOwnershipSwapsOwnerAndManagerRolesAndBlocksSelfOrViewer() {
        val owner = Account(id = 1L, status = AccountStatus.ACTIVE)
        val manager = Account(id = 2L, status = AccountStatus.ACTIVE)
        val viewer = Account(id = 3L, status = AccountStatus.ACTIVE)
        val crew = crew(10L, "Alpha")
        val group = EventOrganizerGroup(id = 100L, name = "Union")

        val ownerCrewMembership = crewMembership(1L, crew, owner, CrewRole.CREW_CAPTAIN)
        val managerCrewMembership = crewMembership(2L, crew, manager, CrewRole.CREW_MANAGER)
        val ownerOrgMembership = EventOrganizerGroupMembership(
            id = 11L, eventOrganizerGroup = group, account = owner, crew = crew,
            role = EventOrganizerGroupRole.EVENT_GROUP_OWNER
        )
        val managerOrgMembership = EventOrganizerGroupMembership(
            id = 12L, eventOrganizerGroup = group, account = manager, crew = crew,
            role = EventOrganizerGroupRole.EVENT_GROUP_MANAGER
        )
        val viewerOrgMembership = EventOrganizerGroupMembership(
            id = 13L, eventOrganizerGroup = group, account = viewer, crew = crew,
            role = EventOrganizerGroupRole.EVENT_GROUP_VIEWER
        )

        whenever(accountRepository.findById(1L)).thenReturn(Optional.of(owner))
        whenever(membershipRepository.findByEventOrganizerGroupIdAndAccountId(100L, 1L))
            .thenReturn(Optional.of(ownerOrgMembership))
        whenever(membershipRepository.findByEventOrganizerGroupIdAndAccountId(100L, 2L))
            .thenReturn(Optional.of(managerOrgMembership))
        whenever(membershipRepository.findByEventOrganizerGroupIdAndAccountId(100L, 3L))
            .thenReturn(Optional.of(viewerOrgMembership))
        whenever(crewMembershipRepository.findByAccountAndStatus(owner, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(ownerCrewMembership))
        whenever(crewMembershipRepository.findByAccountAndStatus(manager, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(managerCrewMembership))

        assertThatThrownBy { service.transferOwnership(1L, 100L, 1L) }
            .isInstanceOf(IllegalArgumentException::class.java)

        assertThatThrownBy { service.transferOwnership(1L, 100L, 3L) }
            .isInstanceOf(IllegalArgumentException::class.java)

        val updatedTarget = service.transferOwnership(1L, 100L, 2L)

        assertThat(updatedTarget.role).isEqualTo(EventOrganizerGroupRole.EVENT_GROUP_OWNER)
        assertThat(ownerOrgMembership.role).isEqualTo(EventOrganizerGroupRole.EVENT_GROUP_MANAGER)
    }

    @Test
    fun acceptInvitationRejectsWhenAccountSwitchedCrew() {
        val invited = Account(id = 2L, status = AccountStatus.ACTIVE)
        val inviter = Account(id = 1L, status = AccountStatus.ACTIVE)
        val originalCrew = crew(10L, "Alpha")
        val newCrew = crew(20L, "Beta")
        val group = EventOrganizerGroup(id = 100L, name = "Union")
        val invitation = EventOrganizerGroupInvitation(
            id = 55L,
            eventOrganizerGroup = group,
            invitedAccount = invited,
            invitedCrew = originalCrew,
            invitedByAccount = inviter,
            proposedRole = EventOrganizerGroupRole.EVENT_GROUP_MANAGER,
            status = OrganizerGroupInvitationStatus.PENDING
        )
        val currentCrewMembership = crewMembership(9L, newCrew, invited, CrewRole.CREW_CAPTAIN)

        whenever(accountRepository.findById(2L)).thenReturn(Optional.of(invited))
        whenever(invitationRepository.findByIdAndInvitedAccountId(55L, 2L)).thenReturn(Optional.of(invitation))
        whenever(crewMembershipRepository.findByAccountAndStatus(invited, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(currentCrewMembership))

        assertThatThrownBy { service.acceptInvitation(2L, 55L) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("crew no longer matches")
    }

    @Test
    fun directAddRequiresDeveloperAccessAndRejectsOwnerRole() {
        val nonDev = Account(id = 1L, status = AccountStatus.ACTIVE)
        val dev = Account(id = 2L, status = AccountStatus.ACTIVE)
        whenever(accountRepository.findById(1L)).thenReturn(Optional.of(nonDev))
        whenever(accountRepository.findById(2L)).thenReturn(Optional.of(dev))
        whenever(developerAccess.isDeveloper(1L)).thenReturn(false)
        whenever(developerAccess.isDeveloper(2L)).thenReturn(true)

        assertThatThrownBy { service.addMemberDirectly(1L, 100L, 3L, EventOrganizerGroupRole.EVENT_GROUP_MANAGER) }
            .isInstanceOf(ForbiddenException::class.java)

        assertThatThrownBy { service.addMemberDirectly(2L, 100L, 3L, EventOrganizerGroupRole.EVENT_GROUP_OWNER) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
