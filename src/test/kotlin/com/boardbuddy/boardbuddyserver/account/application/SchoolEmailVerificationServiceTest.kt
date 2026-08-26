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
import jakarta.annotation.Resource
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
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
@Import(SchoolEmailVerificationService::class, SchoolEmailVerificationServiceTest.Config::class)
class SchoolEmailVerificationServiceTest {

    @Resource lateinit var service: SchoolEmailVerificationService
    @Resource lateinit var sender: CapturingSender
    @Resource lateinit var accounts: AccountRepository
    @Resource lateinit var profiles: AccountProfileRepository
    @Resource lateinit var schools: SchoolRepository
    @Resource lateinit var domains: SchoolEmailDomainRepository
    @Resource lateinit var challenges: SchoolEmailVerificationChallengeRepository
    @Resource lateinit var properties: FoundationAuthProperties

    @BeforeEach
    fun resetLimits() {
        properties.schoolEmailVerification.minRequestIntervalSeconds = 0
        properties.schoolEmailVerification.maxRequestsPerDay = 5
        sender.configured = true
        sender.email = null
        sender.code = null
        sender.link = null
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

    @Test
    fun rejectsAnEmailOutsideTheSelectedSchoolsConfiguredDomain() {
        val account = student("student@another.ac.kr")

        assertThatThrownBy { service.start(account.id!!) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("does not match")
        assertThat(challenges.count()).isZero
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

    private fun student(email: String): Account {
        val school = schools.saveAndFlush(School(name = "Test University"))
        domains.saveAndFlush(SchoolEmailDomain(school = school, domain = "university.ac.kr"))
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
        fun schoolEmailVerificationSender(): CapturingSender {
            return CapturingSender()
        }
    }

    class CapturingSender : SchoolEmailVerificationSender {
        var configured: Boolean = true
        var email: String? = null
        var code: String? = null
        var link: String? = null

        override fun isConfigured(): Boolean {
            return configured
        }

        override fun send(email: String, schoolName: String, code: String, activationLink: String, expiresInSeconds: Long) {
            this.email = email
            this.code = code
            this.link = activationLink
        }
    }
}
