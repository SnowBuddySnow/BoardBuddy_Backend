package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewEventManagerAssignmentRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.data.domain.Pageable
import java.time.Clock
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import java.time.LocalDateTime
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class UserAdminServiceTest {

    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var profileRepository: AccountProfileRepository
    @Mock lateinit var membershipRepository: CrewMembershipRepository
    @Mock lateinit var eventManagerAssignmentRepository: CrewEventManagerAssignmentRepository
    @Mock lateinit var developerAccess: SchoolManagementDeveloperAccess
    @Mock lateinit var schoolRepository: SchoolRepository
    @Mock lateinit var applicationRepository: MembershipApplicationRepository
    @Mock lateinit var clock: Clock
    @InjectMocks lateinit var service: UserAdminService

    @Test
    fun developerSearchReturnsDisplayNameAlongsideIdentifiers() {
        val user = activeAccount(12L)
        val profile = AccountProfile(
            accountId = 12L,
            account = user,
            displayName = "김보드",
            gender = ProfileGender.MALE
        )
        val crew = testCrew(id = 5L, name = "Searchable Crew")
        val membership = activeMembership(100L, user, crew, CrewRole.CREW_MANAGER)
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accountRepository.searchForAdministration(eq("김보드"), any()))
            .thenReturn(listOf(user))
        whenever(profileRepository.findByAccountIdIn(listOf(12L))).thenReturn(listOf(profile))
        whenever(
            membershipRepository.findAllByAccountIdInAndStatus(
                listOf(12L), CrewMembershipStatus.ACTIVE
            )
        ).thenReturn(listOf(membership))

        val result = service.search(99L, " 김보드 ", 25)

        val summary = result.single()
        assertThat(summary.accountId).isEqualTo(12L)
        assertThat(summary.name).isEqualTo("김보드")
        assertThat(summary.accountStatus).isEqualTo(AccountStatus.ACTIVE)
        assertThat(summary.crewMemberships.single().role).isEqualTo(CrewRole.CREW_MANAGER)
    }

    @Test
    fun numericSearchAlsoFindsExactInternalAccountId() {
        val user = activeAccount(12L)
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accountRepository.findById(12L)).thenReturn(Optional.of(user))
        whenever(accountRepository.searchForAdministration(eq("12"), any()))
            .thenReturn(listOf())
        whenever(profileRepository.findByAccountIdIn(listOf(12L))).thenReturn(listOf())

        assertThat(service.search(99L, "12", 25))
            .extracting<Long> { it.accountId }
            .containsExactly(12L)
    }

    @Test
    fun developerCanPromoteAndDemoteActivePlatformAdmin() {
        val user = activeAccount(12L)
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accountRepository.findById(12L)).thenReturn(Optional.of(user))
        whenever(profileRepository.findByAccount(user)).thenReturn(Optional.empty())

        val promoted = service.updatePlatformAdmin(99L, 12L, true)
        val demoted = service.updatePlatformAdmin(99L, 12L, false)

        assertThat(promoted.isPlatformAdmin).isTrue()
        assertThat(demoted.isPlatformAdmin).isFalse()
        assertThat(user.isPlatformAdmin).isFalse()
    }

    @Test
    fun nonDeveloperCannotSearchOrChangeUserAccess() {
        whenever(developerAccess.isDeveloper(2L)).thenReturn(false)

        assertThatThrownBy { service.search(2L, "Kim", 25) }
            .isInstanceOf(ForbiddenException::class.java)
        assertThatThrownBy { service.updatePlatformAdmin(2L, 12L, true) }
            .isInstanceOf(ForbiddenException::class.java)
        verify(accountRepository, never()).searchForAdministration(any(), any())
        verify(accountRepository, never()).findById(any())
    }

    @Test
    fun inactiveAccountCannotBePromoted() {
        val user = Account(id = 12L, status = AccountStatus.SUSPENDED)
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accountRepository.findById(12L)).thenReturn(Optional.of(user))

        assertThatThrownBy { service.updatePlatformAdmin(99L, 12L, true) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("active accounts")
        assertThat(user.isPlatformAdmin).isFalse()
    }

    @Test
    fun developerCanChangeMemberAndManagerRoles() {
        val user = activeAccount(12L)
        val crew = testCrew(id = 5L, name = "Flexible Crew")
        val membership = activeMembership(100L, user, crew, CrewRole.CREW_MEMBER)
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accountRepository.findById(12L)).thenReturn(Optional.of(user))
        whenever(membershipRepository.findAllByAccountIdAndStatus(12L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(membership))
        whenever(profileRepository.findByAccount(user)).thenReturn(Optional.empty())

        val updated = service.updateCrewRole(
            99L, 12L, 5L, CrewRole.CREW_MANAGER
        )

        assertThat(membership.role).isEqualTo(CrewRole.CREW_MANAGER)
        assertThat(updated.crewMemberships.single().role).isEqualTo(CrewRole.CREW_MANAGER)
    }

    @Test
    fun assigningCaptainTransfersExistingCaptainToManager() {
        val user = activeAccount(12L)
        val currentCaptainAccount = activeAccount(13L)
        val crew = testCrew(id = 5L, name = "Flexible Crew")
        val membership = activeMembership(100L, user, crew, CrewRole.CREW_MEMBER)
        val currentCaptain = activeMembership(101L, currentCaptainAccount, crew, CrewRole.CREW_CAPTAIN)
        currentCaptain.updateManagerAccess(true)
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accountRepository.findById(12L)).thenReturn(Optional.of(user))
        whenever(membershipRepository.findAllByAccountIdAndStatus(12L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(membership))
        whenever(
            membershipRepository.findAllByCrewAndStatusAndRole(
                crew, CrewMembershipStatus.ACTIVE, CrewRole.CREW_CAPTAIN
            )
        ).thenReturn(listOf(currentCaptain))
        whenever(profileRepository.findByAccount(user)).thenReturn(Optional.empty())

        service.updateCrewRole(99L, 12L, 5L, CrewRole.CREW_CAPTAIN)

        assertThat(membership.role).isEqualTo(CrewRole.CREW_CAPTAIN)
        assertThat(currentCaptain.role).isEqualTo(CrewRole.CREW_MANAGER)
    }

    @Test
    fun soleCrewCreatorCanBeAssignedCaptainWhenCrewHasNoCaptain() {
        val creator = activeAccount(12L)
        val crew = testCrew(
            id = 5L,
            name = "Creator Crew"
        ).apply { requestedBy = creator }
        val membership = activeMembership(100L, creator, crew, CrewRole.CREW_MANAGER)
        membership.updateManagerAccess(true)
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accountRepository.findById(12L)).thenReturn(Optional.of(creator))
        whenever(membershipRepository.findAllByAccountIdAndStatus(12L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(membership))
        whenever(
            membershipRepository.findAllByCrewAndStatusAndRole(
                crew, CrewMembershipStatus.ACTIVE, CrewRole.CREW_CAPTAIN
            )
        ).thenReturn(listOf())
        whenever(profileRepository.findByAccount(creator)).thenReturn(Optional.empty())

        val updated = service.updateCrewRole(
            99L, 12L, 5L, CrewRole.CREW_CAPTAIN
        )

        assertThat(membership.role).isEqualTo(CrewRole.CREW_CAPTAIN)
        val summary = updated.crewMemberships.single()
        assertThat(summary.role).isEqualTo(CrewRole.CREW_CAPTAIN)
        assertThat(summary.isCrewManager).isTrue()
    }

    @Test
    fun currentCaptainMustBeReplacedInsteadOfDirectlyDemoted() {
        val user = activeAccount(12L)
        val crew = testCrew(id = 5L, name = "Flexible Crew")
        val membership = activeMembership(100L, user, crew, CrewRole.CREW_CAPTAIN)
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accountRepository.findById(12L)).thenReturn(Optional.of(user))
        whenever(membershipRepository.findAllByAccountIdAndStatus(12L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(membership))

        assertThatThrownBy { service.updateCrewRole(99L, 12L, 5L, CrewRole.CREW_MEMBER) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("transfer")
        assertThat(membership.role).isEqualTo(CrewRole.CREW_CAPTAIN)
    }

    @Test
    fun eventManagerAccessIsIndependentFromCrewManagerRole() {
        val developer = activeAccount(99L)
        val user = activeAccount(12L)
        val crew = testCrew(id = 5L, name = "Flexible Crew")
        val membership = activeMembership(100L, user, crew, CrewRole.CREW_MEMBER)
        val assignment = CrewEventManagerAssignment(
            id = 200L,
            crew = crew,
            account = user,
            grantedByAccount = developer
        )
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accountRepository.findById(99L)).thenReturn(Optional.of(developer))
        whenever(accountRepository.findById(12L)).thenReturn(Optional.of(user))
        whenever(membershipRepository.findAllByAccountIdAndStatus(12L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(membership))
        whenever(eventManagerAssignmentRepository.findByCrewAndAccount(crew, user)).thenReturn(Optional.empty())
        whenever(eventManagerAssignmentRepository.save(any<CrewEventManagerAssignment>())).thenReturn(assignment)
        whenever(eventManagerAssignmentRepository.findByAccountId(12L)).thenReturn(listOf(assignment))
        whenever(profileRepository.findByAccount(user)).thenReturn(Optional.empty())

        val updated = service.updateEventManager(99L, 12L, 5L, true)

        assertThat(membership.role).isEqualTo(CrewRole.CREW_MEMBER)
        val summary = updated.crewMemberships.single()
        assertThat(summary.role).isEqualTo(CrewRole.CREW_MEMBER)
        assertThat(summary.isEventManager).isTrue()
        verify(eventManagerAssignmentRepository).save(any<CrewEventManagerAssignment>())
    }

    @Test
    fun captainRetainsInheritedManagerAccessWhenStoredFlagIsCleared() {
        val user = activeAccount(12L)
        val crew = testCrew(id = 5L, name = "Flexible Crew")
        val membership = activeMembership(100L, user, crew, CrewRole.CREW_CAPTAIN)
        membership.updateManagerAccess(true)
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accountRepository.findById(12L)).thenReturn(Optional.of(user))
        whenever(membershipRepository.findAllByAccountIdAndStatus(12L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(membership))
        whenever(profileRepository.findByAccount(user)).thenReturn(Optional.empty())

        val updated = service.updateCrewManager(99L, 12L, 5L, false)

        assertThat(membership.role).isEqualTo(CrewRole.CREW_CAPTAIN)
        val summary = updated.crewMemberships.single()
        assertThat(summary.role).isEqualTo(CrewRole.CREW_CAPTAIN)
        assertThat(summary.isCrewManager).isTrue()
    }

    @Test
    fun captainRetainsInheritedEventManagerAccessWhenAssignmentIsRemoved() {
        val developer = activeAccount(99L)
        val user = activeAccount(12L)
        val crew = testCrew(id = 5L, name = "Flexible Crew")
        val membership = activeMembership(100L, user, crew, CrewRole.CREW_CAPTAIN)
        val assignment = CrewEventManagerAssignment(
            id = 200L,
            crew = crew,
            account = user,
            grantedByAccount = developer
        )
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accountRepository.findById(99L)).thenReturn(Optional.of(developer))
        whenever(accountRepository.findById(12L)).thenReturn(Optional.of(user))
        whenever(membershipRepository.findAllByAccountIdAndStatus(12L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(membership))
        whenever(eventManagerAssignmentRepository.findByCrewAndAccount(crew, user))
            .thenReturn(Optional.of(assignment))
        whenever(eventManagerAssignmentRepository.findByAccountId(12L)).thenReturn(listOf())
        whenever(profileRepository.findByAccount(user)).thenReturn(Optional.empty())

        val updated = service.updateEventManager(99L, 12L, 5L, false)

        assertThat(membership.role).isEqualTo(CrewRole.CREW_CAPTAIN)
        val summary = updated.crewMemberships.single()
        assertThat(summary.role).isEqualTo(CrewRole.CREW_CAPTAIN)
        assertThat(summary.isEventManager).isTrue()
        verify(eventManagerAssignmentRepository).delete(assignment)
    }

    private fun testCrew(id: Long, name: String): CoreCrew {
        return CoreCrew(
            id = id,
            name = name,
            dailyCapacity = 10,
            capacityLimited = true,
            reservationPeriodLimitDays = 7,
            crewPin = "1234",
            crewPinHash = "hash"
        )
    }

    private fun activeAccount(id: Long): Account {
        return Account(id = id, status = AccountStatus.ACTIVE)
    }

    private fun activeMembership(
        id: Long,
        account: Account,
        crew: CoreCrew,
        role: CrewRole
    ): CrewMembership {
        return CrewMembership(
            id = id,
            account = account,
            crew = crew,
            role = role,
            status = CrewMembershipStatus.ACTIVE,
            joinedAt = LocalDateTime.now()
        )
    }
}
