package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.ArgumentCaptor
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class CrewAdminServiceTest {

    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var profileRepository: AccountProfileRepository
    @Mock lateinit var schoolRepository: SchoolRepository
    @Mock lateinit var crewRepository: CoreCrewRepository
    @Mock lateinit var membershipRepository: CrewMembershipRepository
    @Mock lateinit var schoolManagementDeveloperAccess: SchoolManagementDeveloperAccess
    @Mock lateinit var initialPasses: com.boardbuddy.boardbuddyserver.reservation.application.InitialSeasonPassService
    @InjectMocks lateinit var service: CrewAdminService

    @Test
    fun activeUserImmediatelyCreatesCrewAndCaptainWithRandomHashedPin() {
        val requester = activeAccount(1L)
        prepareRequester(requester)
        whenever(crewRepository.save(any<CoreCrew>()))
            .thenAnswer { it.getArgument(0) }

        service.create(1L, command("Test Crew"))

        val captor = ArgumentCaptor.forClass(CoreCrew::class.java)
        verify(crewRepository).save(captor.capture())
        val saved = captor.value
        assertThat(saved.name).isEqualTo("Test Crew")
        assertThat(saved.affiliatedSchool).isNull()
        assertThat(saved.status).isEqualTo(CrewStatus.ACTIVE)
        assertThat(saved.approvalStatus).isEqualTo(CrewApprovalStatus.APPROVED)
        assertThat(saved.requestedBy).isSameAs(requester)
        assertThat(saved.isSeasonHouseActive()).isFalse()
        assertThat(saved.crewPin).matches("\\d{4}")
        assertThat(saved.crewPinHash).isNotEqualTo(saved.crewPin)
        assertThat(BCryptPasswordEncoder().matches(saved.crewPin, saved.crewPinHash)).isTrue()
        // Always-open booking is no longer the default for a new crew.
        assertThat(saved.reservationOpenDay).isEqualTo(java.time.DayOfWeek.WEDNESDAY)
        assertThat(saved.reservationOpenTime).isEqualTo(java.time.LocalTime.of(20, 0))
        // A weekly opening keeps the house default of opening on that day itself.
        assertThat(saved.reservationOpenOffsetDays).isEqualTo(0)
        assertThat(saved.reviewedBy).isNull()
        assertThat(saved.reviewedAt).isNull()
        val membershipCaptor = ArgumentCaptor.forClass(CrewMembership::class.java)
        verify(membershipRepository).save(membershipCaptor.capture())
        val captain = membershipCaptor.value
        assertThat(captain.account).isSameAs(requester)
        assertThat(captain.crew).isSameAs(saved)
        assertThat(captain.role).isEqualTo(CrewRole.CREW_CAPTAIN)
        assertThat(captain.status).isEqualTo(CrewMembershipStatus.ACTIVE)
        assertThat(captain.managerAccess).isTrue()
        verify(schoolManagementDeveloperAccess, never()).isDeveloper(any())
    }

    @Test
    fun inactiveAccountCannotRequestCrewCreation() {
        whenever(accountRepository.findForCrewJoin(2L)).thenReturn(Optional.of(Account(id = 2L)))

        assertThatThrownBy { service.create(2L, command("Test Crew")) }
            .isInstanceOf(ForbiddenException::class.java)
        verify(crewRepository, never()).save(any())
    }

    @Test
    fun activeCrewMemberCannotCreateAnotherCrew() {
        val requester = activeAccount(1L)
        whenever(accountRepository.findForCrewJoin(1L)).thenReturn(Optional.of(requester))
        whenever(membershipRepository.findByAccountAndStatus(requester, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.of(CrewMembership(
                account = requester, crew = approvedCrew(), role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = java.time.LocalDateTime.now()
            )))
        assertThatThrownBy { service.create(1L, command("Another Crew")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("active crew")
        verify(crewRepository, never()).save(any())
        verify(membershipRepository, never()).save(any())
    }

    @Test
    fun requesterCannotCreateSecondPendingCrewRequest() {
        val requester = activeAccount(1L)
        whenever(accountRepository.findForCrewJoin(1L)).thenReturn(Optional.of(requester))
        whenever(membershipRepository.findByAccountAndStatus(requester, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.empty())
        whenever(crewRepository.existsByRequestedByAndApprovalStatus(requester, CrewApprovalStatus.PENDING))
            .thenReturn(true)

        assertThatThrownBy { service.create(1L, command("Second Crew")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("pending")
        verify(crewRepository, never()).save(any())
    }

    @Test
    fun duplicateUnlinkedCrewNameIsRejected() {
        val requester = activeAccount(1L)
        prepareRequester(requester)
        whenever(
            crewRepository.existsByAffiliatedSchoolIsNullAndNameIgnoreCaseAndApprovalStatusNot(
                "Test Crew",
                CrewApprovalStatus.REJECTED
            )
        ).thenReturn(true)

        assertThatThrownBy { service.create(1L, command("Test Crew")) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessage("같은 이름의 크루가 이미 있어요. 기존 크루에 가입하거나 다른 이름을 써 주세요.")
        verify(crewRepository, never()).save(any())
    }

    @Test
    fun creationDoesNotLinkSchoolBeforeSeparateAffiliationApproval() {
        val requester = activeAccount(1L)
        prepareRequester(requester)
        whenever(crewRepository.save(any<CoreCrew>()))
            .thenAnswer { it.getArgument(0) }

        val crew = service.create(1L, command("Independent Crew"))

        assertThat(crew.affiliatedSchool).isNull()
        assertThat(crew.isKusbfAssociated()).isFalse()
        verify(schoolRepository, never()).findById(any<Long>())
    }

    @Test
    fun developerApprovesCrewAndRequesterBecomesCaptain() {
        val developer = activeAccount(99L)
        val requester = activeAccount(1L)
        val crew = pendingCrew(requester)
        whenever(accountRepository.findById(99L)).thenReturn(Optional.of(developer))
        whenever(schoolManagementDeveloperAccess.isDeveloper(99L)).thenReturn(true)
        whenever(crewRepository.findById(10L)).thenReturn(Optional.of(crew))
        whenever(membershipRepository.findByAccountAndStatus(requester, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.empty())
        whenever(membershipRepository.save(any<CrewMembership>()))
            .thenAnswer { it.getArgument(0) }

        val reviewed = service.review(
            99L, 10L,
            CrewAdminService.ReviewCrewCommand(CrewAdminService.CrewApprovalDecision.APPROVE, " approved ")
        )

        assertThat(reviewed.approvalStatus).isEqualTo(CrewApprovalStatus.APPROVED)
        assertThat(reviewed.status).isEqualTo(CrewStatus.ACTIVE)
        assertThat(reviewed.reviewedBy).isSameAs(developer)
        assertThat(reviewed.approvalNote).isEqualTo("approved")
        val membershipCaptor = ArgumentCaptor.forClass(CrewMembership::class.java)
        verify(membershipRepository).save(membershipCaptor.capture())
        assertThat(membershipCaptor.value.account).isSameAs(requester)
        assertThat(membershipCaptor.value.crew).isSameAs(crew)
        assertThat(membershipCaptor.value.role).isEqualTo(CrewRole.CREW_CAPTAIN)
        assertThat(membershipCaptor.value.status).isEqualTo(CrewMembershipStatus.ACTIVE)
    }

    @Test
    fun nonDeveloperCannotReviewCrew() {
        whenever(accountRepository.findById(2L)).thenReturn(Optional.of(activeAccount(2L)))
        whenever(schoolManagementDeveloperAccess.isDeveloper(2L)).thenReturn(false)

        assertThatThrownBy {
            service.review(
                2L, 10L,
                CrewAdminService.ReviewCrewCommand(CrewAdminService.CrewApprovalDecision.APPROVE, null)
            )
        }.isInstanceOf(ForbiddenException::class.java)
        verify(crewRepository, never()).findById(any<Long>())
    }

    @Test
    fun developerRejectsCrewWithoutCreatingMembership() {
        val developer = activeAccount(99L)
        val crew = pendingCrew(activeAccount(1L))
        whenever(accountRepository.findById(99L)).thenReturn(Optional.of(developer))
        whenever(schoolManagementDeveloperAccess.isDeveloper(99L)).thenReturn(true)
        whenever(crewRepository.findById(10L)).thenReturn(Optional.of(crew))

        val reviewed = service.review(
            99L, 10L,
            CrewAdminService.ReviewCrewCommand(CrewAdminService.CrewApprovalDecision.REJECT, "duplicate")
        )

        assertThat(reviewed.approvalStatus).isEqualTo(CrewApprovalStatus.REJECTED)
        assertThat(reviewed.status).isEqualTo(CrewStatus.ARCHIVED)
        verify(membershipRepository, never()).save(any())
    }

    @Test
    fun developerAffiliatesApprovedCrewWithSchool() {
        val developer = activeAccount(99L)
        val school = School(id = 7L, name = "Test University")
        val crew = approvedCrew()
        whenever(accountRepository.findById(99L)).thenReturn(Optional.of(developer))
        whenever(schoolManagementDeveloperAccess.isDeveloper(99L)).thenReturn(true)
        whenever(crewRepository.findById(10L)).thenReturn(Optional.of(crew))
        whenever(schoolRepository.findByIdAndActiveTrue(7L)).thenReturn(Optional.of(school))
        whenever(crewRepository.existsByAffiliatedSchoolAndNameIgnoreCase(school, crew.name)).thenReturn(false)

        val affiliated = service.affiliateSchool(99L, 10L, 7L)

        assertThat(affiliated.affiliatedSchool).isSameAs(school)
        assertThat(affiliated.isKusbfAssociated()).isTrue()
    }

    @Test
    fun pendingCrewCannotBeAffiliatedWithSchool() {
        val developer = activeAccount(99L)
        val school = School(id = 7L, name = "Test University")
        val crew = pendingCrew(activeAccount(1L))
        whenever(accountRepository.findById(99L)).thenReturn(Optional.of(developer))
        whenever(schoolManagementDeveloperAccess.isDeveloper(99L)).thenReturn(true)
        whenever(crewRepository.findById(10L)).thenReturn(Optional.of(crew))
        whenever(schoolRepository.findByIdAndActiveTrue(7L)).thenReturn(Optional.of(school))
        whenever(crewRepository.existsByAffiliatedSchoolAndNameIgnoreCase(school, crew.name)).thenReturn(false)

        assertThatThrownBy { service.affiliateSchool(99L, 10L, 7L) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("approved crews")
    }

    @Test
    fun nonDeveloperCannotAffiliateCrewWithSchool() {
        whenever(accountRepository.findById(2L)).thenReturn(Optional.of(activeAccount(2L)))
        whenever(schoolManagementDeveloperAccess.isDeveloper(2L)).thenReturn(false)

        assertThatThrownBy { service.affiliateSchool(2L, 10L, 7L) }
            .isInstanceOf(ForbiddenException::class.java)
        verify(crewRepository, never()).findById(any<Long>())
    }

    @Test
    fun developerAdminDataIncludesCapabilityAndAllCrews() {
        val developer = activeAccount(99L)
        val requester = activeAccount(1L)
        val crew = approvedCrew(requester)
        val school = School(id = 7L, name = "Test University")
        val requesterProfile = AccountProfile(
            accountId = requester.id,
            account = requester,
            displayName = "김지원",
            school = school,
            gender = ProfileGender.FEMALE
        )
        whenever(accountRepository.findById(99L)).thenReturn(Optional.of(developer))
        whenever(schoolManagementDeveloperAccess.isDeveloper(99L)).thenReturn(true)
        whenever(crewRepository.findAll()).thenReturn(listOf(crew))
        whenever(schoolRepository.findAllByActiveTrue()).thenReturn(listOf(school))
        whenever(profileRepository.findAllById(listOf(requester.id!!))).thenReturn(listOf(requesterProfile))

        val data = service.getAdminData(99L, false)

        assertThat(data.developerAccess).isTrue()
        assertThat(data.crews).containsExactly(crew)
        assertThat(data.schools).containsExactly(school)
        assertThat(data.requesterDetails[requester.id])
            .isEqualTo(CrewAdminService.RequesterDetails("김*원", 7L, "Test University"))
    }

    @Test
    fun requesterNamesArePrivacyMaskedByUnicodeCharacter() {
        assertThat(CrewAdminService.maskName("김지원")).isEqualTo("김*원")
        assertThat(CrewAdminService.maskName("이수")).isEqualTo("이*")
        assertThat(CrewAdminService.maskName("Alex")).isEqualTo("A**x")
        assertThat(CrewAdminService.maskName("민")).isEqualTo("*")
    }

    private fun command(name: String): CrewAdminService.CreateCrewCommand {
        return CrewAdminService.CreateCrewCommand(name, null)
    }

    private fun prepareRequester(requester: Account) {
        whenever(accountRepository.findForCrewJoin(requester.id!!)).thenReturn(Optional.of(requester))
        whenever(membershipRepository.findByAccountAndStatus(requester, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.empty())
        whenever(crewRepository.existsByRequestedByAndApprovalStatus(requester, CrewApprovalStatus.PENDING))
            .thenReturn(false)
        whenever(
            crewRepository.existsByAffiliatedSchoolIsNullAndNameIgnoreCaseAndApprovalStatusNot(
                any(),
                eq(CrewApprovalStatus.REJECTED)
            )
        ).thenReturn(false)
    }

    private fun activeAccount(id: Long): Account {
        return Account(id = id, status = AccountStatus.ACTIVE)
    }

    private fun pendingCrew(requester: Account): CoreCrew {
        return CoreCrew(
            id = 10L,
            name = "Pending Crew",
            status = CrewStatus.INACTIVE,
            approvalStatus = CrewApprovalStatus.PENDING,
            requestedBy = requester,
            seasonHouseActive = false,
            dailyCapacity = 1,
            capacityLimited = false,
            reservationPeriodLimitDays = 0,
            crewPin = "1234",
            crewPinHash = "hash"
        )
    }

    private fun approvedCrew(requester: Account): CoreCrew {
        return CoreCrew(
            id = 10L,
            name = "Approved Crew",
            status = CrewStatus.ACTIVE,
            approvalStatus = CrewApprovalStatus.APPROVED,
            requestedBy = requester,
            seasonHouseActive = false,
            dailyCapacity = 1,
            capacityLimited = false,
            reservationPeriodLimitDays = 0,
            crewPin = "1234",
            crewPinHash = "hash"
        )
    }

    private fun approvedCrew(): CoreCrew {
        return CoreCrew(
            id = 10L,
            name = "Approved Crew",
            status = CrewStatus.ACTIVE,
            approvalStatus = CrewApprovalStatus.APPROVED,
            seasonHouseActive = false,
            dailyCapacity = 1,
            capacityLimited = false,
            reservationPeriodLimitDays = 0,
            crewPin = "1234",
            crewPinHash = "hash"
        )
    }
}
