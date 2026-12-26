package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.SchoolEmailDomain
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailDomainRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationChallengeRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.crew.application.CrewService
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import java.time.Clock
import jakarta.annotation.Resource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import

@DataJpaTest(
    properties = [
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:school-email-verification;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
        "boardbuddy.auth.school-email-verification.proof-pepper=test-school-email-proof-pepper",
        "boardbuddy.auth.school-email-verification.frontend-base-url=https://boardbuddy.example"
    ]
)
@Import(com.boardbuddy.boardbuddyserver.reservation.application.InitialSeasonPassService::class, CrewService::class, PhoneSharingConsentService::class, SchoolEmailVerificationService::class, SchoolEmailVerificationServiceTest.Config::class)
class SchoolEmailVerificationServiceTest {

    @Resource lateinit var service: SchoolEmailVerificationService
    @Resource lateinit var sender: CapturingSender
    @Resource lateinit var accounts: AccountRepository
    @Resource lateinit var profiles: AccountProfileRepository
    @Resource lateinit var schools: SchoolRepository
    @Resource lateinit var domains: SchoolEmailDomainRepository
    @Resource lateinit var challenges: SchoolEmailVerificationChallengeRepository
    @Resource lateinit var properties: FoundationAuthProperties
    @Resource lateinit var crews: CoreCrewRepository
    @Resource lateinit var memberships: CrewMembershipRepository
    @Resource lateinit var applications: MembershipApplicationRepository

    @BeforeEach
    fun resetLimits() {
        properties.schoolEmailVerification.minRequestIntervalSeconds = 0
        properties.schoolEmailVerification.maxRequestsPerDay = 5
        sender.configured = true
        sender.email = null
        sender.code = null
        sender.link = null
        sender.failDelivery = false
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun verificationImmediatelyApprovesPendingCrewApplication(usingLink: Boolean) {
        val account = student("student@university.ac.kr")
        val crew = autoApprovalCrew(account)
        val pending = applications.saveAndFlush(MembershipApplication(
            account = account, crew = crew, status = MembershipApplicationStatus.PENDING))
        val started = service.start(account.id!!)

        if (usingLink) service.activate(sender.link!!.substringAfter("token="))
        else service.confirmCode(account.id!!, started.challengeId, sender.code)

        val membership = memberships.findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE).orElseThrow()
        assertThat(membership.crew.id).isEqualTo(crew.id)
        assertThat(membership.role).isEqualTo(CrewRole.CREW_MEMBER)
        assertThat(membership.managerAccess).isFalse()
        assertThat(pending.status).isEqualTo(MembershipApplicationStatus.APPROVED)
        assertThat(pending.processedByMembership).isNull()
        assertThat(pending.processedAt).isNotNull()
    }

    @Test
    fun disablingOptionBeforeVerificationKeepsApplicationPending() {
        val account = student("student@university.ac.kr")
        val crew = autoApprovalCrew(account)
        val pending = applications.saveAndFlush(MembershipApplication(
            account = account, crew = crew, status = MembershipApplicationStatus.PENDING))
        val started = service.start(account.id!!)
        crew.verifiedSchoolAutoJoinEnabled = false
        crews.saveAndFlush(crew)

        service.confirmCode(account.id!!, started.challengeId, sender.code)

        assertThat(account.universityVerificationStatus).isEqualTo(UniversityVerificationStatus.VERIFIED)
        assertThat(pending.status).isEqualTo(MembershipApplicationStatus.PENDING)
        assertThat(memberships.findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)).isEmpty()
    }

    @Test
    fun verificationWithoutApplicationDoesNotCreateCrewMembership() {
        val account = student("student@university.ac.kr")
        autoApprovalCrew(account)
        val started = service.start(account.id!!)
        service.confirmCode(account.id!!, started.challengeId, sender.code)
        assertThat(memberships.findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE)).isEmpty()
    }

    private fun autoApprovalCrew(account: Account): CoreCrew = crews.saveAndFlush(CoreCrew(
        name = "Auto approval crew", affiliatedSchool = profiles.findByAccount(account).orElseThrow().school,
        status = CrewStatus.ACTIVE, verifiedSchoolAutoJoinEnabled = true, dailyCapacity = 1,
        capacityLimited = false, reservationPeriodLimitDays = 0, crewPin = "0123", crewPinHash = "unused"))

    @Test
    fun sharedDomainVerifiesEachConfiguredCampusOnly() {
        val seoul = schools.saveAndFlush(School(name = "Seoul Campus"))
        val global = schools.saveAndFlush(School(name = "Global Campus"))
        val unrelated = schools.saveAndFlush(School(name = "Other University"))
        domains.saveAndFlush(SchoolEmailDomain(school = unrelated, domain = "other.ac.kr"))

        for ((campus, email) in listOf(seoul to "seoul@hufs.ac.kr", global to "global@hufs.ac.kr")) {
            domains.saveAndFlush(SchoolEmailDomain(school = campus, domain = "hufs.ac.kr"))
            val account = student(email, campus)
            val started = service.start(account.id!!)
            service.confirmCode(account.id!!, started.challengeId, sender.code)
            assertThat(account.universityVerificationStatus).isEqualTo(UniversityVerificationStatus.VERIFIED)
            assertThat(profiles.findByAccount(account).orElseThrow().school?.id).isEqualTo(campus.id)
        }

        val unrelatedAccount = student("unrelated@hufs.ac.kr", unrelated)
        assertThatThrownBy { service.start(unrelatedAccount.id!!) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("does not match")
    }

    @Test
    fun optionalStartIsSkippedWhenEmailDeliveryIsNotConfigured() {
        val account = student("student@university.ac.kr")
        sender.configured = false

        assertThat(service.startIfConfigured(account.id!!)).isEmpty
        assertThat(challenges.count()).isZero
        assertThat(service.status(account.id!!).deliveryAvailable).isFalse
        assertThat(accounts.findById(account.id!!)).get()
            .extracting(Account::universityVerificationStatus)
            .isEqualTo(UniversityVerificationStatus.NOT_VERIFIED)
    }

    @Test
    fun emailContainsBothSixDigitCodeAndActivationLinkAndCodeVerifiesStudent() {
        val account = student("student@university.ac.kr")

        val started = service.start(account.id!!)

        assertThat(sender.code).matches("\\d{6}")
        assertThat(sender.link).startsWith("https://boardbuddy.example/?view=student_verification&token=")
        assertThat(sender.email).isEqualTo("student@university.ac.kr")
        assertThat(started.maskedEmail).isEqualTo("st***@university.ac.kr")
        assertThat(accounts.findById(account.id!!)).get()
            .extracting(Account::universityVerificationStatus)
            .isEqualTo(UniversityVerificationStatus.PENDING)

        val result = service.confirmCode(account.id!!, started.challengeId, sender.code)

        assertThat(result.status).isEqualTo(UniversityVerificationStatus.VERIFIED)
        assertThat(accounts.findById(account.id!!)).get()
            .extracting(Account::universityVerificationStatus)
            .isEqualTo(UniversityVerificationStatus.VERIFIED)
    }

    @Test
    fun activationTokenCanVerifyWithoutAnAuthenticatedAccountId() {
        val account = student("student@university.ac.kr")
        service.start(account.id!!)
        val token = sender.link!!.substring(sender.link!!.indexOf("token=") + 6)

        val result = service.activate(token)

        assertThat(result.accountId).isEqualTo(account.id)
        assertThat(result.status).isEqualTo(UniversityVerificationStatus.VERIFIED)
    }

    @ParameterizedTest
    @ValueSource(strings = ["GENERAL", "REGULAR"])
    fun nonStudentProfilesCannotRequestOrReadVerificationEvenWithAdminAccess(type: String) {
        val account = student("student@university.ac.kr")
        account.userType = AccountType.valueOf(type)
        account.isPlatformAdmin = true

        assertThatThrownBy { service.start(account.id!!) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Only student accounts")
        assertThatThrownBy { service.status(account.id!!) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Only student accounts")
        assertThat(sender.email).isNull()
        assertThat(challenges.count()).isZero
    }

    @Test
    fun aProfileChangedToGeneralCannotUseAnEarlierStudentProof() {
        val account = student("student@university.ac.kr")
        val started = service.start(account.id!!)
        val token = sender.link!!.substringAfter("token=")
        account.userType = AccountType.REGULAR

        assertThatThrownBy { service.activate(token) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("changed")
        assertThatThrownBy { service.confirmCode(account.id!!, started.challengeId, sender.code) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("changed")
        assertThat(account.userType).isEqualTo(AccountType.REGULAR)
        assertThat(challenges.findById(started.challengeId).orElseThrow().verifiedAt).isNull()
    }

    @Test
    fun consumingLinkAlsoInvalidatesItsCodeAndRejectsLinkReplay() {
        val account = student("student@university.ac.kr")
        val started = service.start(account.id!!)
        val token = sender.link!!.substringAfter("token=")
        service.activate(token)

        assertThatThrownBy { service.confirmCode(account.id!!, started.challengeId, sender.code) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThatThrownBy { service.activate(token) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(account.userType).isEqualTo(AccountType.KUSBF)
    }

    @Test
    fun rejectsAnEmailOutsideTheSelectedSchoolsConfiguredDomain() {
        val account = student("student@another.ac.kr")

        assertThatThrownBy { service.start(account.id!!) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("does not match")
        assertThat(challenges.count()).isZero
    }

    @ParameterizedTest
    @ValueSource(strings = ["guest.university.ac.kr", "alumni.university.ac.kr", "ret.university.ac.kr"])
    fun rejectsSubdomainsThatHaveNotBeenExplicitlyRegistered(domain: String) {
        val account = student("student@$domain")

        assertThatThrownBy { service.start(account.id!!) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("does not match")

        assertThat(challenges.count()).isZero
        assertThat(sender.email).isNull()
    }

    @Test
    fun explicitlyRegisteredStudentSubdomainCanReceiveVerificationMail() {
        val account = student("student@mail.university.ac.kr")
        val school = profiles.findById(account.id!!).orElseThrow().school!!
        domains.saveAndFlush(SchoolEmailDomain(school = school, domain = "mail.university.ac.kr"))

        service.start(account.id!!)

        assertThat(sender.email).isEqualTo("student@mail.university.ac.kr")
        assertThat(challenges.count()).isEqualTo(1)
    }

    @Test
    fun existingStudentCanReplaceCanonicalEmailBeforeRequestingVerification() {
        val account = student("old@another.ac.kr")

        service.start(account.id!!, "new.student@university.ac.kr")

        assertThat(profiles.findById(account.id!!)).get()
            .extracting(AccountProfile::email)
            .isEqualTo("new.student@university.ac.kr")
        assertThat(sender.email).isEqualTo("new.student@university.ac.kr")
    }

    @Test
    fun invalidCodeAttemptIsPersisted() {
        val account = student("student@university.ac.kr")
        val started = service.start(account.id!!)

        assertThatThrownBy { service.confirmCode(account.id!!, started.challengeId, "000000") }
            .isInstanceOf(InvalidSchoolEmailVerificationCodeException::class.java)

        assertThat(challenges.findById(started.challengeId)).get()
            .extracting { it.failedAttempts }
            .isEqualTo(1)
    }

    @Test
    fun unavailableOptionalDeliveryDoesNotBlockOnboardingOrLeaveAnUnsentChallenge() {
        val account = student("student@university.ac.kr")
        sender.failDelivery = true
        assertThat(service.startIfConfigured(account.id!!)).isEmpty
        assertThat(challenges.count()).isZero
        assertThat(accounts.findById(account.id!!).orElseThrow().universityVerificationStatus)
            .isEqualTo(UniversityVerificationStatus.NOT_VERIFIED)
    }

    @Test
    fun consumingCodeAlsoInvalidatesTheLinkAndRejectsCodeReplay() {
        val account = student("student@university.ac.kr")
        val started = service.start(account.id!!)
        val code = sender.code
        val token = sender.link!!.substringAfter("token=")
        service.confirmCode(account.id!!, started.challengeId, code)
        assertThatThrownBy { service.activate(token) }.isInstanceOf(IllegalStateException::class.java)
        assertThatThrownBy { service.confirmCode(account.id!!, started.challengeId, code) }
            .isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun expiredProofAndChangedSchoolOrEmailCannotVerifyAnAccount() {
        val account = student("student@university.ac.kr")
        val started = service.start(account.id!!)
        val challenge = challenges.findById(started.challengeId).orElseThrow()
        challenge.expiresAt = java.time.LocalDateTime.now().minusSeconds(1)
        assertThatThrownBy { service.confirmCode(account.id!!, started.challengeId, sender.code) }
            .isInstanceOf(IllegalStateException::class.java)
        challenge.expiresAt = java.time.LocalDateTime.now().plusMinutes(15)
        val profile = profiles.findById(account.id!!).orElseThrow()
        profile.updateEmail("changed@university.ac.kr")
        assertThatThrownBy { service.activate(sender.link!!.substringAfter("token=")) }
            .hasMessageContaining("changed")
        profile.updateEmail("student@university.ac.kr")
        profile.school = schools.saveAndFlush(School(name = "Other school"))
        assertThatThrownBy { service.confirmCode(account.id!!, started.challengeId, sender.code) }
            .hasMessageContaining("changed")
    }

    @Test
    fun resendCooldownAndDailyLimitAreEnforced() {
        val account = student("student@university.ac.kr")
        properties.schoolEmailVerification.minRequestIntervalSeconds = 60
        service.start(account.id!!)
        assertThatThrownBy { service.start(account.id!!) }.isInstanceOf(IllegalStateException::class.java)
        properties.schoolEmailVerification.minRequestIntervalSeconds = 0
        properties.schoolEmailVerification.maxRequestsPerDay = 1
        assertThatThrownBy { service.start(account.id!!) }.isInstanceOf(IllegalStateException::class.java)
    }

    private fun student(email: String): Account {
        val school = schools.saveAndFlush(School(name = "Test University"))
        domains.saveAndFlush(SchoolEmailDomain(school = school, domain = "university.ac.kr"))
        return student(email, school)
    }

    private fun student(email: String, school: School): Account {
        val account = accounts.saveAndFlush(
            Account(status = AccountStatus.ACTIVE, userType = AccountType.KUSBF)
        )
        profiles.saveAndFlush(
            AccountProfile(
                account = account,
                displayName = "Student",
                email = email,
                school = school,
                studentNumber = "20260001",
                gender = ProfileGender.FEMALE
            )
        )
        return account
    }

    @TestConfiguration
    @EnableConfigurationProperties(FoundationAuthProperties::class)
    class Config {
        @Bean
        fun clock(): Clock = Clock.systemUTC()

        @Bean
        fun schoolEmailVerificationSender(): CapturingSender {
            return CapturingSender()
        }
    }

    class CapturingSender : SchoolEmailVerificationSender {
        var configured: Boolean = true
        var email: String? = null
        var code: String? = null
        var link: String? = null
        var failDelivery: Boolean = false

        override fun isConfigured(): Boolean {
            return configured
        }

        override fun send(email: String, schoolName: String, code: String, activationLink: String, expiresInSeconds: Long) {
            if (failDelivery) throw com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationUnavailableException("Synthetic transport failure")
            this.email = email
            this.code = code
            this.link = activationLink
        }
    }
}
