package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.*
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.*
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class UserAdminCrewApplicationTest {
    @Mock lateinit var accounts: AccountRepository
    @Mock lateinit var profiles: AccountProfileRepository
    @Mock lateinit var memberships: CrewMembershipRepository
    @Mock lateinit var assignments: CrewEventManagerAssignmentRepository
    @Mock lateinit var developerAccess: SchoolManagementDeveloperAccess
    @Mock lateinit var schools: SchoolRepository
    @Mock lateinit var applications: MembershipApplicationRepository
    private val clock = Clock.fixed(Instant.parse("2026-11-10T01:00:00Z"), ZoneId.of("Asia/Seoul"))

    private fun service() = UserAdminService(accounts, profiles, memberships, assignments, developerAccess, schools, applications, clock)
    private val user = Account(id = 12L, status = AccountStatus.ACTIVE)
    private val crew = CoreCrew(id = 5L, name = "대기 크루", status = CrewStatus.ACTIVE,
        dailyCapacity = 10, capacityLimited = true, reservationPeriodLimitDays = 7,
        crewPin = "1234", crewPinHash = "hash", schoolVerificationRequired = true)
    private val pending = MembershipApplication(id = 7L, account = user, crew = crew,
        status = MembershipApplicationStatus.PENDING, createdAt = LocalDateTime.now(clock).minusDays(1))

    private fun allowDeveloper() {
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accounts.findForCrewJoin(12L)).thenReturn(Optional.of(user))
    }
    private fun allowApplication() {
        allowDeveloper()
        whenever(applications.findForProcessing(7L, user)).thenReturn(Optional.of(pending))
    }

    @Test
    fun searchIncludesPendingAndResolvedApplicationsForUsersWithoutMemberships() {
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accounts.searchForAdministration(eq("대기"), any())).thenReturn(listOf(user))
        val rejected = MembershipApplication(id = 8L, account = user, crew = crew,
            status = MembershipApplicationStatus.REJECTED, processedAt = LocalDateTime.now(clock))
        whenever(applications.findAllByAccountIdInOrderByCreatedAtDescIdDesc(listOf(12L)))
            .thenReturn(listOf(rejected, pending))
        val summary = service().search(99L, "대기", 25).single()
        assertThat(summary.crewMemberships).isEmpty()
        assertThat(summary.crewApplications.map { it.status })
            .containsExactly(MembershipApplicationStatus.REJECTED, MembershipApplicationStatus.PENDING)
        assertThat(summary.crewApplications.last().crewName).isEqualTo("대기 크루")
        assertThat(summary.crewApplications.last().createdAt).isEqualTo(pending.createdAt)
        assertThat(summary.crewApplications.last().crewJoinable).isTrue()
        verify(applications).findAllByAccountIdInOrderByCreatedAtDescIdDesc(listOf(12L))
    }

    @Test
    fun developerApprovesWithoutCrewMembershipOrSchoolVerificationAndReturnsUpdatedSummary() {
        allowApplication()
        whenever(memberships.findForCrewJoin(user, CrewMembershipStatus.ACTIVE)).thenReturn(Optional.empty())
        whenever(profiles.findByAccount(user)).thenReturn(Optional.empty())
        whenever(applications.findAllByAccountIdInOrderByCreatedAtDescIdDesc(listOf(12L))).thenReturn(listOf(pending))
        whenever(memberships.save(any<CrewMembership>())).thenAnswer {
            val saved = it.getArgument<CrewMembership>(0)
            whenever(memberships.findAllByAccountIdAndStatus(12L, CrewMembershipStatus.ACTIVE)).thenReturn(listOf(saved))
            saved
        }
        val summary = service().approveCrewApplication(99L, 12L, 7L)
        assertThat(pending.status).isEqualTo(MembershipApplicationStatus.APPROVED)
        assertThat(pending.processedAt).isEqualTo(LocalDateTime.now(clock))
        assertThat(pending.processedByMembership).isNull()
        assertThat(user.universityVerificationStatus).isEqualTo(UniversityVerificationStatus.NOT_VERIFIED)
        assertThat(summary.crewApplications.single().status).isEqualTo(MembershipApplicationStatus.APPROVED)
        assertThat(summary.crewMemberships.single().role).isEqualTo(CrewRole.CREW_MEMBER)
        verify(memberships).save(check<CrewMembership> {
            assertThat(it.account).isSameAs(user)
            assertThat(it.crew).isSameAs(crew)
            assertThat(it.managerAccess).isFalse()
            assertThat(it.joinedAt).isEqualTo(LocalDateTime.now(clock))
        })
    }

    @Test
    fun nonDeveloperIncludingPlatformAdminCannotBypassApproval() {
        assertThatThrownBy { service().approveCrewApplication(2L, 12L, 7L) }
            .isInstanceOf(ForbiddenException::class.java)
        verifyNoInteractions(accounts, applications, memberships)
    }

    @ParameterizedTest
    @EnumSource(value = AccountStatus::class, names = ["PENDING_PROFILE", "SUSPENDED", "DELETED"])
    fun inactiveAccountsCannotBeApproved(status: AccountStatus) {
        allowDeveloper()
        user.status = status
        assertThatThrownBy { service().approveCrewApplication(99L, 12L, 7L) }
            .isInstanceOf(IllegalStateException::class.java)
        verifyNoInteractions(applications, memberships)
    }

    @Test
    fun applicationMustBelongToSelectedAccount() {
        allowDeveloper()
        whenever(applications.findForProcessing(7L, user)).thenReturn(Optional.empty())
        assertThatThrownBy { service().approveCrewApplication(99L, 12L, 7L) }
            .isInstanceOf(ResourceNotFoundException::class.java)
        verifyNoInteractions(memberships)
    }

    @ParameterizedTest
    @EnumSource(value = MembershipApplicationStatus::class, names = ["APPROVED", "REJECTED", "CANCELED"])
    fun resolvedApplicationsCannotBeApprovedAgain(status: MembershipApplicationStatus) {
        allowApplication()
        pending.status = status
        assertThatThrownBy { service().approveCrewApplication(99L, 12L, 7L) }
            .isInstanceOf(IllegalStateException::class.java)
        verifyNoInteractions(memberships)
    }

    @Test
    fun existingCrewMembershipBlocksApproval() {
        allowApplication()
        whenever(memberships.findForCrewJoin(user, CrewMembershipStatus.ACTIVE)).thenReturn(Optional.of(
            CrewMembership(account = user, crew = crew, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now(clock))))
        assertThatThrownBy { service().approveCrewApplication(99L, 12L, 7L) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(pending.status).isEqualTo(MembershipApplicationStatus.PENDING)
        verify(memberships, never()).save(any())
    }

    @ParameterizedTest
    @EnumSource(value = CrewApprovalStatus::class, names = ["PENDING", "REJECTED"])
    fun crewItselfMustBeApproved(status: CrewApprovalStatus) {
        allowApplication()
        crew.approvalStatus = status
        assertThatThrownBy { service().approveCrewApplication(99L, 12L, 7L) }
            .isInstanceOf(IllegalStateException::class.java)
        verifyNoInteractions(memberships)
    }

    @Test
    fun inactiveCrewCannotBeJoined() {
        allowApplication()
        crew.status = CrewStatus.INACTIVE
        assertThatThrownBy { service().approveCrewApplication(99L, 12L, 7L) }
            .isInstanceOf(IllegalStateException::class.java)
        verifyNoInteractions(memberships)
    }
}
