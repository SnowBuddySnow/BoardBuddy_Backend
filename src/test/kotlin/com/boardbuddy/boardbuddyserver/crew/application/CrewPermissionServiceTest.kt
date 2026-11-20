package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.domain.OperationPermission
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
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
class CrewPermissionServiceTest {

    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var accountProfileRepository: AccountProfileRepository
    @Mock lateinit var crewRepository: CoreCrewRepository
    @Mock lateinit var membershipRepository: CrewMembershipRepository
    @Mock lateinit var eventManagerAssignmentRepository: CrewEventManagerAssignmentRepository
    @Mock lateinit var organizerGroupMembershipRepository: EventOrganizerGroupMembershipRepository

    private lateinit var service: CrewPermissionService

    private fun crew(id: Long, name: String, status: CrewStatus) = CoreCrew(
        id = id,
        name = name,
        status = status,
        dailyCapacity = 20,
        capacityLimited = true,
        reservationPeriodLimitDays = 14,
        crewPinHash = "hash",
        crewPin = "1234"
    )

    private fun membership(
        id: Long,
        crew: CoreCrew,
        account: Account,
        role: CrewRole,
        managerAccess: Boolean = false
    ) = CrewMembership(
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
        service = CrewPermissionService(
            accountRepository,
            accountProfileRepository,
            crewRepository,
            membershipRepository,
            eventManagerAssignmentRepository,
            organizerGroupMembershipRepository
        )
    }

    @Test
    fun platformAdminReceivesAllOperationPermissionsAndEventManagerAccess() {
        val admin = Account(id = 1L, status = AccountStatus.ACTIVE, isPlatformAdmin = true)
        val inactiveCrew = crew(10L, "Paused Crew", CrewStatus.INACTIVE)

        assertThat(service.permissionsFor(admin)).containsExactlyInAnyOrder(*OperationPermission.entries.toTypedArray())
        assertThat(service.canManageReservations(admin, inactiveCrew)).isTrue()
        assertThat(service.isEventManager(admin, inactiveCrew)).isTrue()
        assertThat(service.canAssignEventManagers(admin, inactiveCrew)).isTrue()
    }

    @Test
    fun grantAndRevokeEventManagerRequireCaptainAndActiveTargetMember() {
        val captain = Account(id = 10L, status = AccountStatus.ACTIVE)
        val member = Account(id = 11L, status = AccountStatus.ACTIVE)
        val outsider = Account(id = 12L, status = AccountStatus.ACTIVE)
        val crew = crew(5L, "Alpine", CrewStatus.ACTIVE)

        val captainMembership = membership(1L, crew, captain, CrewRole.CREW_CAPTAIN, managerAccess = true)
        val memberMembership = membership(2L, crew, member, CrewRole.CREW_MEMBER)

        whenever(accountRepository.findById(10L)).thenReturn(Optional.of(captain))
        whenever(accountRepository.findById(11L)).thenReturn(Optional.of(member))
        whenever(accountRepository.findById(12L)).thenReturn(Optional.of(outsider))
        whenever(crewRepository.findById(5L)).thenReturn(Optional.of(crew))
        whenever(membershipRepository.findByAccountAndCrewAndStatus(captain, crew, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(captainMembership))
        whenever(membershipRepository.findByAccountAndCrewAndStatus(member, crew, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(memberMembership))
        whenever(membershipRepository.findByAccountAndCrewAndStatus(outsider, crew, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.empty())

        assertThatThrownBy { service.grantEventManager(11L, 5L, 12L) }
            .isInstanceOf(ForbiddenException::class.java)

        assertThatThrownBy { service.grantEventManager(10L, 5L, 12L) }
            .isInstanceOf(IllegalArgumentException::class.java)

        whenever(eventManagerAssignmentRepository.findByCrewAndAccount(crew, member)).thenReturn(Optional.empty())
        whenever(eventManagerAssignmentRepository.save(any())).thenAnswer { it.getArgument<CrewEventManagerAssignment>(0) }

        val granted = service.grantEventManager(10L, 5L, 11L)
        assertThat(granted.account).isEqualTo(member)
        assertThat(granted.grantedByAccount).isEqualTo(captain)

        whenever(eventManagerAssignmentRepository.findByCrewAndAccount(crew, member)).thenReturn(Optional.of(granted))
        service.revokeEventManager(10L, 5L, 11L)
        verify(eventManagerAssignmentRepository).delete(granted)
    }

    @Test
    fun permissionsForCombinesActiveCrewRolesAssignmentsAndCertifiedOrganizerGroups() {
        val member = Account(id = 20L, status = AccountStatus.ACTIVE)
        val activeCrew = crew(7L, "Boarders", CrewStatus.ACTIVE)
        val inactiveCrew = crew(8L, "Dormant", CrewStatus.INACTIVE)
        val activeMembership = membership(10L, activeCrew, member, CrewRole.CREW_MEMBER, managerAccess = false)
        val inactiveMembership = membership(11L, inactiveCrew, member, CrewRole.CREW_CAPTAIN, managerAccess = true)
        val assignment = CrewEventManagerAssignment(crew = activeCrew, account = member, grantedByAccount = member)
        val group = EventOrganizerGroup(id = 50L, name = "연합 모임")
        val orgMembership = EventOrganizerGroupMembership(
            id = 60L,
            eventOrganizerGroup = group,
            account = member,
            crew = activeCrew,
            role = EventOrganizerGroupRole.EVENT_GROUP_MANAGER
        )

        whenever(membershipRepository.findAllByAccountIdAndStatus(20L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(activeMembership, inactiveMembership))
        whenever(eventManagerAssignmentRepository.findByAccountId(20L)).thenReturn(listOf(assignment))
        whenever(membershipRepository.findByAccountAndCrewAndStatus(member, activeCrew, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(activeMembership))
        whenever(organizerGroupMembershipRepository.findByAccountId(20L)).thenReturn(listOf(orgMembership))
        whenever(eventManagerAssignmentRepository.existsByCrewAndAccount(activeCrew, member)).thenReturn(true)

        val permissions = service.permissionsFor(member)

        assertThat(permissions).containsExactlyInAnyOrder(
            OperationPermission.PARTIES_CREATE,
            OperationPermission.EVENT_GROUPS_CREATE,
            OperationPermission.EVENT_GROUPS_VIEW,
            OperationPermission.EVENT_GROUPS_MANAGE,
            OperationPermission.PARTIES_MANAGE
        )
        assertThat(permissions).doesNotContain(
            OperationPermission.CREW_MEMBERS_MANAGE,
            OperationPermission.RESERVATIONS_MANAGE
        )
    }

    @Test
    fun listCrewMemberAccessRequiresActiveMemberOrAdminAndResolvesDisplayNames() {
        val member = Account(id = 30L, status = AccountStatus.ACTIVE)
        val outsider = Account(id = 31L, status = AccountStatus.ACTIVE)
        val crew = crew(9L, "Snow", CrewStatus.ACTIVE)
        val membership = membership(1L, crew, member, CrewRole.CREW_CAPTAIN, managerAccess = true)
        val profile = AccountProfile(
            accountId = 30L, account = member, displayName = "Captain Kim", gender = ProfileGender.MALE
        )

        whenever(accountRepository.findById(30L)).thenReturn(Optional.of(member))
        whenever(accountRepository.findById(31L)).thenReturn(Optional.of(outsider))
        whenever(crewRepository.findById(9L)).thenReturn(Optional.of(crew))
        whenever(membershipRepository.findByAccountAndCrewAndStatus(outsider, crew, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.empty())
        whenever(membershipRepository.findByAccountAndCrewAndStatus(member, crew, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(membership))
        whenever(membershipRepository.findAllByCrewAndStatus(crew, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(membership))
        whenever(accountProfileRepository.findByAccount(member)).thenReturn(Optional.of(profile))

        assertThatThrownBy { service.listCrewMemberAccess(31L, 9L) }
            .isInstanceOf(ForbiddenException::class.java)

        val accessList = service.listCrewMemberAccess(30L, 9L)
        assertThat(accessList).hasSize(1)
        assertThat(accessList[0].displayName).isEqualTo("Captain Kim")
        assertThat(accessList[0].eventManager).isTrue()
    }
}
