package com.boardbuddy.boardbuddyserver.crew.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplication
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.BeforeEach
import org.springframework.test.util.ReflectionTestUtils
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.Mockito.any
import org.mockito.Mockito.never
import java.time.LocalDateTime
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.mockito.junit.jupiter.MockitoExtension
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class CrewSchoolVerificationPolicyTest {

    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var profileRepository: AccountProfileRepository
    @Mock lateinit var crewRepository: CoreCrewRepository
    @Mock lateinit var membershipRepository: CrewMembershipRepository
    @Mock lateinit var applicationRepository: MembershipApplicationRepository
    @Mock lateinit var bookingRepository: ReservationBookingRepository
    @Mock lateinit var clock: Clock
    @Mock lateinit var events: org.springframework.context.ApplicationEventPublisher
    @InjectMocks lateinit var service: CrewService

    @BeforeEach
    fun enableEnforcementForLegacyPolicyCoverage() {
        ReflectionTestUtils.setField(service, "schoolVerificationEnforcementEnabled", true)
    }

    @Test
    fun unverifiedAccountCannotApplyWhenCrewRequiresSchoolVerification() {
        val applicant = account(1L, UniversityVerificationStatus.NOT_VERIFIED)
        val crew = crew(true)
        prepareApplicationLookup(applicant, crew)

        assertThatThrownBy { service.apply(applicant.id!!, crew.id!!, "1234") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("School verification is required")
        verify(applicationRepository, never()).save(any())
    }

    @Test
    fun verifiedAccountCanApplyWhenCrewRequiresSchoolVerification() {
        val applicant = account(1L, UniversityVerificationStatus.VERIFIED)
        val crew = crew(true)
        prepareApplicationLookup(applicant, crew)
        `when`(membershipRepository.findForCrewJoin(applicant, CrewMembershipStatus.ACTIVE))
            .thenReturn(Optional.empty())
        `when`(
            applicationRepository.existsByAccountAndCrewAndStatus(
                applicant,
                crew,
                MembershipApplicationStatus.PENDING
            )
        ).thenReturn(false)

        service.apply(applicant.id!!, crew.id!!, "1234")

        verify(applicationRepository).save(any(MembershipApplication::class.java))
    }

    @Test
    fun pendingUnverifiedApplicationCannotBeApprovedAfterPolicyIsEnabled() {
        val manager = account(9L, UniversityVerificationStatus.NOT_VERIFIED)
        val applicant = account(1L, UniversityVerificationStatus.NOT_VERIFIED)
        val crew = crew(true)
        val managerMembership = managerMembership(manager, crew)
        val application = MembershipApplication(
            id = 55L,
            account = applicant,
            crew = crew,
            status = MembershipApplicationStatus.PENDING
        )
        prepareManagerLookup(manager, crew, managerMembership)
        `when`(applicationRepository.findApplicantId(application.id!!, crew.id!!)).thenReturn(applicant.id!!)
        `when`(applicationRepository.findForProcessing(application.id!!, applicant)).thenReturn(Optional.of(application))
        `when`(accountRepository.findForCrewJoin(applicant.id!!)).thenReturn(Optional.of(applicant))
        prepareClock()

        assertThatThrownBy {
            service.processApplication(
                manager.id!!, crew.id!!, application.id!!, true
            )
        }.isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("School verification is required")

        assertThat(application.status).isEqualTo(MembershipApplicationStatus.PENDING)
        verify(membershipRepository, never()).save(any())
    }

    @Test
    fun enablingPolicyDoesNotRevokeExistingMemberships() {
        val manager = account(9L, UniversityVerificationStatus.NOT_VERIFIED)
        val crew = crew(false)
        val existingMembership = managerMembership(manager, crew)
        prepareManagerLookup(manager, crew, existingMembership)

        service.update(
            manager.id!!, crew.id!!, CrewService.UpdateCrewCommand(
                null, null, null, null, null, null, null, null, true
            )
        )

        assertThat(crew.isSchoolVerificationRequired()).isTrue()
        assertThat(existingMembership.status).isEqualTo(CrewMembershipStatus.ACTIVE)
    }

    private fun prepareCrewLookup(account: Account, crew: CoreCrew) {
        `when`(accountRepository.findById(account.id!!)).thenReturn(Optional.of(account))
        `when`(crewRepository.findById(crew.id!!)).thenReturn(Optional.of(crew))
    }

    private fun prepareApplicationLookup(account: Account, crew: CoreCrew) {
        `when`(accountRepository.findForCrewJoin(account.id!!)).thenReturn(Optional.of(account))
        `when`(crewRepository.findById(crew.id!!)).thenReturn(Optional.of(crew))
    }

    private fun prepareManagerLookup(manager: Account, crew: CoreCrew, membership: CrewMembership) {
        prepareCrewLookup(manager, crew)
        `when`(
            membershipRepository.findByAccountAndCrewAndStatus(
                manager,
                crew,
                CrewMembershipStatus.ACTIVE
            )
        ).thenReturn(Optional.of(membership))
    }

    private fun prepareClock() {
        `when`(clock.instant()).thenReturn(Instant.parse("2026-08-24T12:00:00Z"))
        `when`(clock.zone).thenReturn(ZoneOffset.UTC)
    }

    private fun account(id: Long, verificationStatus: UniversityVerificationStatus): Account {
        return Account(
            id = id,
            status = com.boardbuddy.boardbuddyserver.account.domain.AccountStatus.ACTIVE,
            universityVerificationStatus = verificationStatus
        )
    }

    private fun crew(schoolVerificationRequired: Boolean): CoreCrew {
        return CoreCrew(
            id = 11L,
            name = "Verification Crew",
            status = CrewStatus.ACTIVE,
            schoolVerificationRequired = schoolVerificationRequired,
            dailyCapacity = 1,
            capacityLimited = false,
            reservationPeriodLimitDays = 0,
            crewPin = "1234",
            crewPinHash = BCryptPasswordEncoder().encode("1234")!!
        )
    }

    private fun managerMembership(manager: Account, crew: CoreCrew): CrewMembership {
        return CrewMembership(
            id = 20L,
            account = manager,
            crew = crew,
            role = CrewRole.CREW_MANAGER,
            status = CrewMembershipStatus.ACTIVE,
            joinedAt = LocalDateTime.now()
        ).apply { updateManagerAccess(true) }
    }
}
