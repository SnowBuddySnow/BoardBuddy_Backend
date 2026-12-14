package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.dao.DataIntegrityViolationException
import java.time.Clock
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import java.time.LocalDateTime
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class UserAdminStudentProfileTest {
    @Mock lateinit var accountRepository: AccountRepository
    @Mock lateinit var profileRepository: AccountProfileRepository
    @Mock lateinit var schoolRepository: SchoolRepository
    @Mock lateinit var membershipRepository: CrewMembershipRepository
    @Mock lateinit var developerAccess: SchoolManagementDeveloperAccess
    @Mock lateinit var applicationRepository: MembershipApplicationRepository
    @Mock lateinit var clock: Clock
    @Mock lateinit var crews: com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
    @Mock lateinit var initialPasses: com.boardbuddy.boardbuddyserver.reservation.application.InitialSeasonPassService
    @InjectMocks lateinit var service: UserAdminService

    @ParameterizedTest
    @EnumSource(value = AccountType::class, names = ["GENERAL", "REGULAR"])
    fun conversionKeepsAccountAndCrewAccessAndRequiresSeparateEmailVerification(type: AccountType) {
        val account = target(type = type).apply {
            isPlatformAdmin = true
            universityVerificationStatus = UniversityVerificationStatus.PENDING
        }
        val profile = profile(account)
        val crew = CoreCrew(id = 8L, name = "Crew", crewPin = "1234", crewPinHash = "hash",
            dailyCapacity = 10, capacityLimited = true, reservationPeriodLimitDays = 7)
        val membership = CrewMembership(id = 1L, account = account, crew = crew, role = CrewRole.CREW_CAPTAIN,
            status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now())
        whenever(membershipRepository.findAllByAccountIdAndStatus(12L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(membership))

        val result = service.convertToStudent(99L, 12L, " 김학생 ", 3L, " 001234 ")

        assertThat(result.accountId).isEqualTo(12L)
        assertThat(result.name).isEqualTo("김학생")
        assertThat(result.userType).isEqualTo(AccountType.KUSBF)
        assertThat(result.universityVerificationStatus).isEqualTo(UniversityVerificationStatus.NOT_VERIFIED)
        assertThat(result.isPlatformAdmin).isTrue()
        assertThat(result.crewMemberships.single().role).isEqualTo(CrewRole.CREW_CAPTAIN)
        assertThat(profile.studentNumber).isEqualTo("001234")
        assertThat(profile.school!!.id).isEqualTo(3L)
        assertThat(profile.email).isEqualTo("existing@example.com")
        assertThat(profile.gender).isEqualTo(ProfileGender.FEMALE)
        verify(profileRepository).saveAndFlush(profile)
    }

    @Test
    fun nonDeveloperIsRejectedBeforeLookingUpTheTarget() {
        assertThatThrownBy { service.convertToStudent(2L, 12L, "실명", 3L, "001234") }
            .isInstanceOf(ForbiddenException::class.java)
        verifyNoInteractions(accountRepository, profileRepository, schoolRepository)
    }

    @ParameterizedTest
    @EnumSource(value = AccountStatus::class, names = ["PENDING_PROFILE", "SUSPENDED", "DELETED"])
    fun inactiveAccountsCannotBeConverted(status: AccountStatus) {
        val account = target(status = status)
        assertThatThrownBy { service.convertToStudent(99L, 12L, "실명", 3L, "001234") }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(account.userType).isEqualTo(AccountType.REGULAR)
        verifyNoInteractions(profileRepository, schoolRepository)
    }

    @Test
    fun existingStudentCannotHaveTheirIdentityOrVerificationOverwritten() {
        val account = target(type = AccountType.KUSBF).apply { markUniversityVerified() }
        assertThatThrownBy { service.convertToStudent(99L, 12L, "다른 이름", 3L, "001234") }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(account.universityVerificationStatus).isEqualTo(UniversityVerificationStatus.VERIFIED)
        verifyNoInteractions(profileRepository, schoolRepository)
    }

    @Test
    fun whitespaceAndOversizedIdentityFieldsAreRejectedBeforeLookingUpASchool() {
        target()
        listOf(" " to "001", "실명" to " ", "x".repeat(51) to "001", "실명" to "1".repeat(31))
            .forEach { (name, number) ->
                assertThatThrownBy { service.convertToStudent(99L, 12L, name, 3L, number) }
                    .isInstanceOf(IllegalArgumentException::class.java)
            }
        verifyNoInteractions(profileRepository, schoolRepository)
    }

    @Test
    fun inactiveOrMissingSchoolIsRejectedWithoutChangingTheAccount() {
        val account = target()
        whenever(schoolRepository.findByIdAndActiveTrue(3L)).thenReturn(Optional.empty())
        assertThatThrownBy { service.convertToStudent(99L, 12L, "실명", 3L, "001234") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(account.userType).isEqualTo(AccountType.REGULAR)
    }

    @Test
    fun duplicateSchoolAndStudentNumberIsRejectedBeforeChangingTheProfile() {
        val account = target()
        val profile = profile(account)
        whenever(profileRepository.existsBySchoolIdAndStudentNumber(3L, "001234")).thenReturn(true)
        assertThatThrownBy { service.convertToStudent(99L, 12L, "실명", 3L, " 001234 ") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("이미 등록된")
        assertThat(account.userType).isEqualTo(AccountType.REGULAR)
        assertThat(profile.displayName).isEqualTo("닉네임")
        assertThat(profile.school).isNull()
    }

    @Test
    fun simultaneousDuplicateConversionReturnsAnActionableError() {
        val account = target()
        profile(account)
        whenever(profileRepository.saveAndFlush(any<AccountProfile>()))
            .thenThrow(DataIntegrityViolationException("duplicate school/student"))
        assertThatThrownBy { service.convertToStudent(99L, 12L, "실명", 3L, "001234") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("이미 등록된")
    }

    private fun target(type: AccountType = AccountType.REGULAR, status: AccountStatus = AccountStatus.ACTIVE): Account {
        val account = Account(id = 12L, status = status, userType = type)
        whenever(developerAccess.isDeveloper(99L)).thenReturn(true)
        whenever(accountRepository.findById(12L)).thenReturn(Optional.of(account))
        return account
    }

    private fun profile(account: Account): AccountProfile {
        val school = School(id = 3L, name = "대학교")
        val profile = AccountProfile(accountId = 12L, account = account, displayName = "닉네임",
            email = "existing@example.com", gender = ProfileGender.FEMALE)
        whenever(schoolRepository.findByIdAndActiveTrue(3L)).thenReturn(Optional.of(school))
        whenever(profileRepository.findByAccount(account)).thenReturn(Optional.of(profile))
        return profile
    }
}
