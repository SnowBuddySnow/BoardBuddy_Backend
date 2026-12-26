package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.account.application.SchoolEmailVerified
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.*
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class CrewAutoJoinServiceTest {
    @Mock lateinit var accounts: AccountRepository
    @Mock lateinit var profiles: AccountProfileRepository
    @Mock lateinit var crews: CoreCrewRepository
    @Mock lateinit var memberships: CrewMembershipRepository
    @Mock lateinit var applications: MembershipApplicationRepository
    @Mock lateinit var bookings: ReservationBookingRepository
    private val clock = Clock.fixed(Instant.parse("2026-10-29T00:00:00Z"), ZoneOffset.UTC)
    private val school = School(id = 10, name = "Crew school")
    private lateinit var service: CrewService
    private lateinit var account: Account
    private lateinit var crew: CoreCrew

    @BeforeEach
    fun setup() {
        service = CrewService(accounts, profiles, crews, memberships, applications, bookings, org.mockito.Mockito.mock(com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseCrewRepository::class.java), clock, org.mockito.Mockito.mock(org.springframework.context.ApplicationEventPublisher::class.java), org.mockito.kotlin.mock(), org.mockito.kotlin.mock())
        account = Account(id = 1, status = AccountStatus.ACTIVE, userType = AccountType.KUSBF,
            universityVerificationStatus = UniversityVerificationStatus.VERIFIED)
        crew = CoreCrew(id = 11, name = "Crew", affiliatedSchool = school, status = CrewStatus.ACTIVE,
            verifiedSchoolAutoJoinEnabled = true, dailyCapacity = 1, capacityLimited = false,
            reservationPeriodLimitDays = 0, crewPin = "0123", crewPinHash = PIN_HASH)
    }

    @Test
    fun verifiedStudentOfCrewSchoolJoinsImmediatelyWithAnAuditRecord() {
        prepareJoin()
        prepareSchool(school)
        whenever(applications.findAllByAccountAndCrewAndStatus(account, crew, MembershipApplicationStatus.PENDING))
            .thenReturn(emptyList())
        whenever(applications.save(any())).thenAnswer { it.getArgument<MembershipApplication>(0) }

        assertThat(service.apply(1, 11).status).isEqualTo(CrewService.JoinStatus.JOINED)

        argumentCaptor<CrewMembership>().apply {
            verify(memberships).save(capture())
            assertThat(firstValue.role).isEqualTo(CrewRole.CREW_MEMBER)
            assertThat(firstValue.status).isEqualTo(CrewMembershipStatus.ACTIVE)
            assertThat(firstValue.managerAccess).isFalse()
            assertThat(firstValue.joinedAt).isEqualTo(LocalDateTime.now(clock))
        }
        argumentCaptor<MembershipApplication>().apply {
            verify(applications).save(capture())
            assertThat(firstValue.status).isEqualTo(MembershipApplicationStatus.APPROVED)
            assertThat(firstValue.processedByMembership).isNull()
            assertThat(firstValue.processedAt).isEqualTo(LocalDateTime.now(clock))
        }
    }

    @Test
    fun verifiedStudentUpgradesTheirExistingPendingApplication() {
        prepareJoin()
        prepareSchool(school)
        val pending = MembershipApplication(id = 2, account = account, crew = crew, status = MembershipApplicationStatus.PENDING)
        whenever(applications.findAllByAccountAndCrewAndStatus(account, crew, MembershipApplicationStatus.PENDING))
            .thenReturn(listOf(pending))

        assertThat(service.apply(1, 11).status).isEqualTo(CrewService.JoinStatus.JOINED)
        assertThat(pending.status).isEqualTo(MembershipApplicationStatus.APPROVED)
        verify(applications, never()).save(any())
    }

    @ParameterizedTest
    @EnumSource(UniversityVerificationStatus::class, names = ["NOT_VERIFIED", "PENDING"])
    fun unverifiedApplicantsFallBackToReviewEvenWithLegacyRestriction(status: UniversityVerificationStatus) {
        account.universityVerificationStatus = status
        prepareJoin()
        assertPending()
        verifyNoInteractions(profiles)
    }

    @Test
    fun verifiedStudentOfAnotherSchoolFallsBackToReview() {
        prepareJoin()
        prepareSchool(School(id = 12, name = "Other school"))
        assertPending()
    }

    @Test
    fun missingProfileFallsBackToReview() {
        prepareJoin()
        assertPending()
    }

    @Test
    fun crewWithoutAnAffiliatedSchoolUsesReview() {
        crew.affiliatedSchool = null
        prepareJoin()
        assertPending()
        verifyNoInteractions(profiles)
    }

    @Test
    fun generalAccountCannotAutoJoinEvenWithVerifiedFlag() {
        account.userType = AccountType.GENERAL
        prepareJoin()
        assertPending()
    }

    @Test
    fun optionDefaultsOffAndVerifiedStudentsStillNeedReview() {
        crew.verifiedSchoolAutoJoinEnabled = false
        prepareJoin()
        assertPending()
        verifyNoInteractions(profiles)
    }

    @Test
    fun crewSearchNoLongerAsksForAPinButAClosedCrewTakesNoRequests() {
        crew.joinRequestsClosed = true
        prepareLookup()
        assertThatThrownBy { service.apply(1, 11) }.hasMessage("This crew is not accepting join requests")
        verifyNoInteractions(memberships, applications, profiles)
    }

    @Test
    fun unconditionalApprovalJoinsACrewSearchRequestAtOnce() {
        crew.verifiedSchoolAutoJoinEnabled = false
        crew.inviteLinkAutoJoinEnabled = true
        prepareJoin()
        whenever(applications.findAllByAccountAndCrewAndStatus(account, crew, MembershipApplicationStatus.PENDING))
            .thenReturn(emptyList())
        whenever(applications.save(any())).thenAnswer { it.getArgument<MembershipApplication>(0) }
        assertThat(service.apply(1, 11).status).isEqualTo(CrewService.JoinStatus.JOINED)
        verifyNoInteractions(profiles)
    }

    @Test
    fun unapprovedCrewCannotBeJoined() {
        crew.approvalStatus = CrewApprovalStatus.PENDING
        prepareLookup()
        assertThatThrownBy { service.apply(1, 11) }.hasMessage("Crew is not active")
        verifyNoInteractions(memberships, applications, profiles)
    }

    @Test
    fun existingActiveMembershipPreventsAnotherJoinIncludingRetries() {
        prepareJoin()
        whenever(memberships.findForCrewJoin(account, CrewMembershipStatus.ACTIVE)).thenReturn(Optional.of(member()))
        assertThatThrownBy { service.apply(1, 11) }.hasMessage("Account already belongs to a crew")
        verify(applications, never()).save(any())
        verify(memberships, never()).save(any())
    }

    @Test
    fun duplicatePendingApplicationIsRejected() {
        account.universityVerificationStatus = UniversityVerificationStatus.NOT_VERIFIED
        prepareJoin()
        whenever(applications.existsByAccountAndCrewAndStatus(account, crew, MembershipApplicationStatus.PENDING)).thenReturn(true)
        assertThatThrownBy { service.apply(1, 11) }.hasMessage("A pending application already exists")
        verify(applications, never()).save(any())
    }

    @ParameterizedTest
    @EnumSource(CrewRole::class)
    fun onlyCaptainAndManagersCanChangePolicy(role: CrewRole) {
        prepareManager(role)
        val command = CrewService.UpdateCrewCommand(null, null, null, null, null, null, null, null, null, true)
        if (role == CrewRole.CREW_MEMBER) {
            assertThatThrownBy { service.update(1, 11, command) }.isInstanceOf(ForbiddenException::class.java)
        } else {
            crew.verifiedSchoolAutoJoinEnabled = false
            service.update(1, 11, command)
            assertThat(crew.verifiedSchoolAutoJoinEnabled).isTrue()
        }
    }

    @Test
    fun managerCanApproveAnUnverifiedFallbackApplication() {
        val manager = member(CrewRole.CREW_MANAGER)
        prepareManager(CrewRole.CREW_MANAGER, manager)
        val applicant = Account(id = 2, status = AccountStatus.ACTIVE)
        val pending = MembershipApplication(id = 3, account = applicant, crew = crew, status = MembershipApplicationStatus.PENDING)
        whenever(applications.findApplicantId(3, 11)).thenReturn(2)
        whenever(applications.findForProcessing(3, applicant)).thenReturn(Optional.of(pending))
        whenever(accounts.findForCrewJoin(2)).thenReturn(Optional.of(applicant))

        service.processApplication(1, 11, 3, true)

        assertThat(pending.status).isEqualTo(MembershipApplicationStatus.APPROVED)
        assertThat(pending.processedByMembership).isSameAs(manager)
        verify(memberships).save(any())
    }

    @ParameterizedTest
    @EnumSource(MembershipApplicationStatus::class, names = ["REJECTED", "CANCELED", "APPROVED"])
    fun verificationDoesNotReviveProcessedApplications(status: MembershipApplicationStatus) {
        whenever(accounts.findForCrewJoin(1)).thenReturn(Optional.of(account))
        val application = MembershipApplication(id = 2, account = account, crew = crew, status = status)
        whenever(applications.findAllByAccountOrderByCreatedAtDesc(account)).thenReturn(listOf(application))
        service.approveAfterSchoolVerification(SchoolEmailVerified(1))
        verify(memberships, never()).save(any())
        assertThat(application.status).isEqualTo(status)
    }

    @Test
    fun verificationDoesNotJoinAnotherCrewWhenAlreadyAMember() {
        whenever(accounts.findForCrewJoin(1)).thenReturn(Optional.of(account))
        whenever(memberships.findForCrewJoin(account, CrewMembershipStatus.ACTIVE)).thenReturn(Optional.of(member()))
        service.approveAfterSchoolVerification(SchoolEmailVerified(1))
        verifyNoInteractions(applications, profiles)
        verify(memberships, never()).save(any())
    }

    @Test
    fun verificationSkipsOtherSchoolsAndInactiveCrews() {
        whenever(accounts.findForCrewJoin(1)).thenReturn(Optional.of(account))
        prepareSchool(School(id = 12, name = "Other school"))
        val application = MembershipApplication(id = 2, account = account, crew = crew, status = MembershipApplicationStatus.PENDING)
        whenever(applications.findAllByAccountOrderByCreatedAtDesc(account)).thenReturn(listOf(application))
        service.approveAfterSchoolVerification(SchoolEmailVerified(1))
        crew.status = CrewStatus.INACTIVE
        service.approveAfterSchoolVerification(SchoolEmailVerified(1))
        crew.status = CrewStatus.ACTIVE
        crew.approvalStatus = CrewApprovalStatus.REJECTED
        service.approveAfterSchoolVerification(SchoolEmailVerified(1))
        verify(memberships, never()).save(any())
        assertThat(application.status).isEqualTo(MembershipApplicationStatus.PENDING)
    }

    @Test
    fun verificationApprovesOnlyTheEarliestEligibleCrew() {
        whenever(accounts.findForCrewJoin(1)).thenReturn(Optional.of(account))
        prepareSchool(school)
        val secondCrew = CoreCrew(id = 12, name = "Second crew", affiliatedSchool = school,
            status = CrewStatus.ACTIVE, verifiedSchoolAutoJoinEnabled = true, dailyCapacity = 1,
            capacityLimited = false, reservationPeriodLimitDays = 0, crewPin = "0123", crewPinHash = PIN_HASH)
        val first = MembershipApplication(id = 2, account = account, crew = crew, status = MembershipApplicationStatus.PENDING)
        val second = MembershipApplication(id = 3, account = account, crew = secondCrew, status = MembershipApplicationStatus.PENDING)
        whenever(applications.findAllByAccountOrderByCreatedAtDesc(account)).thenReturn(listOf(second, first))
        service.approveAfterSchoolVerification(SchoolEmailVerified(1))
        argumentCaptor<CrewMembership>().apply {
            verify(memberships).save(capture())
            assertThat(firstValue.crew).isSameAs(crew)
        }
        assertThat(first.status).isEqualTo(MembershipApplicationStatus.APPROVED)
        assertThat(second.status).isEqualTo(MembershipApplicationStatus.PENDING)
    }

    private fun prepareLookup() {
        whenever(accounts.findForCrewJoin(1)).thenReturn(Optional.of(account))
        whenever(crews.findForInvitation(11)).thenReturn(Optional.of(crew))
    }

    private fun prepareJoin() {
        prepareLookup()
        whenever(memberships.findForCrewJoin(account, CrewMembershipStatus.ACTIVE)).thenReturn(Optional.empty())
    }

    private fun prepareSchool(school: School) {
        whenever(profiles.findByAccount(account)).thenReturn(Optional.of(AccountProfile(
            account = account, displayName = "Student", gender = ProfileGender.FEMALE, school = school)))
    }

    private fun assertPending() {
        assertThat(service.apply(1, 11).status).isEqualTo(CrewService.JoinStatus.PENDING)
        argumentCaptor<MembershipApplication>().apply {
            verify(applications).save(capture())
            assertThat(firstValue.status).isEqualTo(MembershipApplicationStatus.PENDING)
        }
        verify(memberships, never()).save(any())
    }

    private fun prepareManager(role: CrewRole, membership: CrewMembership = member(role)) {
        whenever(accounts.findById(1)).thenReturn(Optional.of(account))
        whenever(crews.findById(11)).thenReturn(Optional.of(crew))
        whenever(memberships.findByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(membership))
    }

    private fun member(role: CrewRole = CrewRole.CREW_MEMBER) = CrewMembership(
        account = account, crew = crew, role = role, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now(clock))

    companion object {
        private val PIN_HASH = BCryptPasswordEncoder().encode("0123")!!
    }
}
