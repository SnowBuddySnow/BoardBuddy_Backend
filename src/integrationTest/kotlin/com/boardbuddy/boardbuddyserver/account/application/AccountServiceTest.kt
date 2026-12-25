package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.domain.SignupPolicy
import com.boardbuddy.boardbuddyserver.account.infrastructure.SignupPolicyRepository
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.account.domain.AccountConsentKind
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountConsentRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import jakarta.annotation.Resource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.BeforeEach
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest
import org.springframework.context.annotation.Import
import java.time.LocalDateTime

@DataJpaTest(
    properties = [
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:account-service;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
        "boardbuddy.auth.phone-verification.required=true"
    ]
)
@Import(AccountService::class, PhoneSharingConsentService::class, SignupPolicyService::class, SchoolManagementDeveloperAccess::class, AccountServiceTest.Config::class)
class AccountServiceTest {

    @EnableConfigurationProperties(FoundationAuthProperties::class)
    class Config {
        @org.springframework.context.annotation.Bean
        fun clock(): java.time.Clock = java.time.Clock.systemDefaultZone()
    }

    @Resource
    private lateinit var accountService: AccountService

    @Resource
    private lateinit var accountRepository: AccountRepository

    @Resource
    private lateinit var accountProfileRepository: AccountProfileRepository

    @Resource
    private lateinit var accountConsentRepository: AccountConsentRepository

    @Resource
    private lateinit var schoolRepository: SchoolRepository

    @Resource
    private lateinit var socialIdentityRepository: SocialIdentityRepository

    @Resource
    private lateinit var verifiedPhoneIdentityRepository: VerifiedPhoneIdentityRepository

    @Resource
    private lateinit var authProperties: FoundationAuthProperties

    @Resource
    private lateinit var signupPolicyRepository: SignupPolicyRepository

    @BeforeEach
    fun allowSignupForExistingProfileValidationScenarios() {
        signupPolicyRepository.saveAndFlush(SignupPolicy(regularEnabled = true))
    }

    @Test
    fun registerOrFindSocialAccountIsIdempotentForProviderIdentity() {
        val command = SocialAccountCommand(
            SocialLoginProvider.KAKAO,
            "kakao-123",
            "member@example.com",
            "https://example.com/profile.png"
        )

        val first = accountService.registerOrFindSocialAccount(command)
        val second = accountService.registerOrFindSocialAccount(command)

        assertThat(second.id).isEqualTo(first.id)
        assertThat(accountRepository.count()).isEqualTo(1)
        assertThat(socialIdentityRepository.count()).isEqualTo(1)
    }

    @Test
    fun studentProfileStoresSchoolAndActivatesAccount() {
        val account = accountService.registerOrFindSocialAccount(
            SocialAccountCommand(
                SocialLoginProvider.NAVER,
                "naver-123",
                "member@example.com",
                null
            )
        )
        val school = schoolRepository.saveAndFlush(School(name = "KAIST"))
        verifiedPhoneIdentityRepository.saveAndFlush(
            VerifiedPhoneIdentity(
                account = account,
                normalizedPhoneNumber = "+821000000000",
                verifiedAt = LocalDateTime.now()
            )
        )

        val profile = accountService.completeProfile(
            account.id!!,
            AccountProfileCommand(
                AccountType.KUSBF,
                "Jane",
                "jane@example.com",
                school.id,
                "20260001",
                ProfileGender.FEMALE,
                "010-0000-0000"
            )
        )

        assertThat(profile.accountId).isEqualTo(account.id)
        assertThat(profile.school?.id).isEqualTo(school.id)
        assertThat(profile.studentNumber).isEqualTo("20260001")
        assertThat(profile.email).isEqualTo("jane@example.com")
        assertThat(accountProfileRepository.findById(account.id!!)).isPresent
        val saved = accountRepository.findById(account.id!!).get()
        assertThat(saved.status).isEqualTo(AccountStatus.ACTIVE)
        assertThat(saved.userType).isEqualTo(AccountType.KUSBF)
    }

    @Test
    fun completedProfileCannotBeSubmittedAgain() {
        val account = accountService.registerOrFindSocialAccount(
            SocialAccountCommand(
                SocialLoginProvider.KAKAO,
                "kakao-complete-once",
                null,
                null
            )
        )
        verifiedPhoneIdentityRepository.saveAndFlush(
            VerifiedPhoneIdentity(
                account = account,
                normalizedPhoneNumber = "+821055556666",
                verifiedAt = LocalDateTime.now()
            )
        )
        val command = AccountProfileCommand(
            AccountType.REGULAR,
            "Complete Once",
            null,
            null,
            null,
            ProfileGender.MALE,
            "010-5555-6666"
        )

        accountService.completeProfile(account.id!!, command)

        assertThatThrownBy { accountService.completeProfile(account.id!!, command) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("already been completed")
    }

    @Test
    fun signupConsentsAndPhoneSharingChangesAreKeptAsHistory() {
        val account = accountService.registerOrFindSocialAccount(
            SocialAccountCommand(SocialLoginProvider.KAKAO, "kakao-consent-history", null, null)
        )
        verifiedPhoneIdentityRepository.saveAndFlush(
            VerifiedPhoneIdentity(account = account, normalizedPhoneNumber = "+821055557777", verifiedAt = LocalDateTime.now())
        )
        val signup = AccountConsentKind.entries.filter { it.signup }.map { SignupConsent(it, "2026-12-09") }
        val command = AccountProfileCommand(
            AccountType.REGULAR, "Consent Member", null, null, null, ProfileGender.MALE, "010-5555-7777", consents = signup
        )

        // A form that reports consents must report every required one.
        assertThatThrownBy { accountService.completeProfile(account.id!!, command.copy(consents = signup.drop(1))) }
            .isInstanceOf(IllegalArgumentException::class.java)
        accountService.completeProfile(account.id!!, command)
        // Saving the same choice again is not a new consent.
        listOf(false, true, true, false).forEach { accountService.updatePhoneSharing(account.id!!, it, "2026-12-09") }

        val history = accountConsentRepository.findAllByAccountIdOrderByIdAsc(account.id!!)
        assertThat(history.map { it.kind to it.agreed }).containsExactly(
            AccountConsentKind.TERMS_OF_SERVICE to true,
            AccountConsentKind.PRIVACY_COLLECTION to true,
            AccountConsentKind.THIRD_PARTY_PROVISION to true,
            AccountConsentKind.AGE_OVER_14 to true,
            AccountConsentKind.PHONE_SHARING_ALWAYS to true,
            AccountConsentKind.PHONE_SHARING_ALWAYS to false
        )
        assertThat(history).allMatch { it.documentVersion == "2026-12-09" }
    }

    @Test
    fun studentProfileRejectsInactiveSchool() {
        val account = accountService.registerOrFindSocialAccount(
            SocialAccountCommand(
                SocialLoginProvider.KAKAO,
                "kakao-inactive-school",
                null,
                null
            )
        )
        val school = schoolRepository.saveAndFlush(
            School(name = "Inactive University", active = false)
        )
        verifiedPhoneIdentityRepository.saveAndFlush(
            VerifiedPhoneIdentity(
                account = account,
                normalizedPhoneNumber = "+821077778888",
                verifiedAt = LocalDateTime.now()
            )
        )

        assertThatThrownBy {
            accountService.completeProfile(
                account.id!!,
                AccountProfileCommand(
                    AccountType.KUSBF,
                    "Inactive Student",
                    "student@inactive.example",
                    school.id,
                    "20260002",
                    ProfileGender.FEMALE,
                    "010-7777-8888"
                )
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Active school not found")
    }

    @Test
    fun studentProfileRequiresSchool() {
        val account = accountService.registerOrFindSocialAccount(
            SocialAccountCommand(
                SocialLoginProvider.NAVER,
                "naver-456",
                "member2@example.com",
                null
            )
        )

        assertThatThrownBy {
            accountService.completeProfile(
                account.id!!,
                AccountProfileCommand(
                    AccountType.KUSBF,
                    "Jane",
                    null,
                    null,
                    null,
                    ProfileGender.FEMALE,
                    "010-0000-0000"
                )
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Student profile requires a school")
    }

    @Test
    fun studentProfileRequiresStudentId() {
        val account = accountService.registerOrFindSocialAccount(
            SocialAccountCommand(
                SocialLoginProvider.NAVER,
                "naver-student-no-number",
                null,
                null
            )
        )
        val school = schoolRepository.saveAndFlush(School(name = "Yonsei University"))
        verifiedPhoneIdentityRepository.saveAndFlush(
            VerifiedPhoneIdentity(
                account = account,
                normalizedPhoneNumber = "+821033334444",
                verifiedAt = LocalDateTime.now()
            )
        )

        assertThatThrownBy {
            accountService.completeProfile(
                account.id!!,
                AccountProfileCommand(
                    AccountType.KUSBF,
                    "Student",
                    null,
                    school.id,
                    null,
                    ProfileGender.FEMALE,
                    "010-3333-4444"
                )
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("student ID")
    }

    @Test
    fun staleGeneralAccountCanConfirmRegularProfileWithoutRecreatingProfile() {
        val account = accountRepository.saveAndFlush(
            Account(status = AccountStatus.ACTIVE, userType = AccountType.GENERAL)
        )
        val staleSchool = schoolRepository.saveAndFlush(School(name = "Legacy School"))
        val original = accountProfileRepository.saveAndFlush(
            AccountProfile(
                account = account,
                displayName = "Legacy General",
                school = staleSchool,
                studentNumber = "legacy-number",
                gender = ProfileGender.MALE
            )
        )

        val confirmed = accountService.confirmProfileType(
            account.id!!,
            ProfileTypeConfirmationCommand(AccountType.REGULAR, null, null, null, null)
        )

        assertThat(confirmed.accountId).isEqualTo(original.accountId)
        assertThat(confirmed.displayName).isEqualTo("Legacy General")
        assertThat(confirmed.school).isNull()
        assertThat(confirmed.studentNumber).isNull()
        assertThat(account.userType).isEqualTo(AccountType.REGULAR)
    }

    @Test
    fun staleGeneralAccountCanConfirmStudentProfile() {
        val account = accountRepository.saveAndFlush(
            Account(status = AccountStatus.ACTIVE, userType = AccountType.GENERAL)
        )
        val profile = accountProfileRepository.saveAndFlush(
            AccountProfile(
                account = account,
                displayName = "Legacy Student",
                gender = ProfileGender.FEMALE
            )
        )
        val school = schoolRepository.saveAndFlush(School(name = "Confirmed School"))

        val confirmed = accountService.confirmProfileType(
            account.id!!,
            ProfileTypeConfirmationCommand(
                AccountType.KUSBF,
                "  Kim Student  ",
                "student@confirmed.example",
                school.id,
                "20260002"
            )
        )

        assertThat(confirmed.accountId).isEqualTo(profile.accountId)
        assertThat(confirmed.displayName).isEqualTo("Kim Student")
        assertThat(confirmed.school?.id).isEqualTo(school.id)
        assertThat(confirmed.studentNumber).isEqualTo("20260002")
        assertThat(confirmed.email).isEqualTo("student@confirmed.example")
        assertThat(account.userType).isEqualTo(AccountType.KUSBF)
    }

    @Test
    fun staleGeneralAccountCannotConfirmStudentProfileWithoutRealName() {
        val account = accountRepository.saveAndFlush(
            Account(status = AccountStatus.ACTIVE, userType = AccountType.GENERAL)
        )
        accountProfileRepository.saveAndFlush(
            AccountProfile(
                account = account,
                displayName = "Legacy Nickname",
                gender = ProfileGender.MALE
            )
        )
        val school = schoolRepository.saveAndFlush(School(name = "Roster School"))

        assertThatThrownBy {
            accountService.confirmProfileType(
                account.id!!,
                ProfileTypeConfirmationCommand(AccountType.KUSBF, "  ", null, school.id, null)
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("real name")
    }

    @Test
    fun staleGeneralAccountCannotConfirmStudentProfileWithoutStudentId() {
        val account = accountRepository.saveAndFlush(
            Account(status = AccountStatus.ACTIVE, userType = AccountType.GENERAL)
        )
        accountProfileRepository.saveAndFlush(
            AccountProfile(
                account = account,
                displayName = "Legacy Nickname",
                gender = ProfileGender.MALE
            )
        )
        val school = schoolRepository.saveAndFlush(School(name = "Student ID School"))

        assertThatThrownBy {
            accountService.confirmProfileType(
                account.id!!,
                ProfileTypeConfirmationCommand(AccountType.KUSBF, "Kim Student", null, school.id, "  ")
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("student ID")
    }

    @Test
    fun confirmedProfileTypeCannotBeSubmittedAgain() {
        val account = accountRepository.saveAndFlush(
            Account(status = AccountStatus.ACTIVE, userType = AccountType.REGULAR)
        )
        accountProfileRepository.saveAndFlush(
            AccountProfile(
                account = account,
                displayName = "Confirmed",
                gender = ProfileGender.MALE
            )
        )

        assertThatThrownBy {
            accountService.confirmProfileType(
                account.id!!,
                ProfileTypeConfirmationCommand(AccountType.REGULAR, null, null, null, null)
            )
        }.isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("already been confirmed")
    }

    @Test
    fun profileRequiresGender() {
        val account = accountService.registerOrFindSocialAccount(
            SocialAccountCommand(
                SocialLoginProvider.KAKAO,
                "kakao-no-gender",
                null,
                null
            )
        )

        assertThatThrownBy {
            accountService.completeProfile(
                account.id!!,
                AccountProfileCommand(
                    AccountType.GENERAL,
                    "Boarder",
                    null,
                    null,
                    null,
                    null as ProfileGender?,
                    "010-1111-2222"
                )
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Gender is required")
    }

    @Test
    fun profileRequiresVerifiedPhoneNumber() {
        val account = accountService.registerOrFindSocialAccount(
            SocialAccountCommand(
                SocialLoginProvider.KAKAO,
                "kakao-unverified-phone",
                null,
                null
            )
        )

        assertThatThrownBy {
            accountService.completeProfile(
                account.id!!,
                AccountProfileCommand(
                    AccountType.GENERAL,
                    "Boarder",
                    null,
                    null,
                    null,
                    ProfileGender.MALE,
                    "010-2222-3333"
                )
            )
        }.isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Phone number must be verified")
    }

    @Test
    fun developmentPolicyCanSkipPhoneVerification() {
        val account = accountService.registerOrFindSocialAccount(
            SocialAccountCommand(
                SocialLoginProvider.KAKAO,
                "kakao-dev-phone-bypass",
                null,
                null
            )
        )

        authProperties.phoneVerification.isRequired = false
        try {
            val profile = accountService.completeProfile(
                account.id!!,
                AccountProfileCommand(
                    AccountType.GENERAL,
                    "Dev Boarder",
                    null,
                    null,
                    null,
                    ProfileGender.MALE,
                    "010-4444-5555"
                )
            )

            assertThat(verifiedPhoneIdentityRepository.findByAccountId(account.id!!)).isEmpty
            assertThat(profile.account.userType).isEqualTo(AccountType.REGULAR)
        } finally {
            authProperties.phoneVerification.isRequired = true
        }
    }
}
