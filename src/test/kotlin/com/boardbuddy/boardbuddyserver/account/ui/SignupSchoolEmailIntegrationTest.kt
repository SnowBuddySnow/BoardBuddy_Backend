package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.*
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.*
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.*
import org.junit.jupiter.api.*
import org.mockito.kotlin.*
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.http.MediaType
import java.time.LocalDateTime
import java.util.UUID

@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
class SignupSchoolEmailIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("signup_email")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
        @JvmStatic @AfterAll fun close() = mysql.close()
    }
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var profiles: AccountProfileRepository
    @Autowired lateinit var schools: SchoolRepository
    @Autowired lateinit var domains: SchoolEmailDomainRepository
    @Autowired lateinit var proofs: SchoolEmailVerificationChallengeRepository
    @Autowired lateinit var phones: VerifiedPhoneIdentityRepository
    @Autowired lateinit var verification: SchoolEmailVerificationService
    @Autowired lateinit var accountService: AccountService
    @Autowired lateinit var settings: FoundationAuthProperties
    @MockitoBean lateinit var sender: SchoolEmailVerificationSender
    private var code = ""
    private var link = ""
    @BeforeEach fun prepare() {
        settings.schoolEmailVerification.minRequestIntervalSeconds = 0
        settings.schoolEmailVerification.maxRequestsPerDay = 5
        whenever(sender.isConfigured()).thenReturn(true)
        doAnswer { invocation -> code = invocation.getArgument(2); link = invocation.getArgument(3); null }
            .whenever(sender).send(any(),any(),any(),any(),any())
    }
    private fun pending(): Account {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.PENDING_PROFILE))
        phones.saveAndFlush(VerifiedPhoneIdentity(account = account, normalizedPhoneNumber = PhoneVerificationService.normalizeKoreanMobile("010" + account.id!!.toString().padStart(8,'0')), verifiedAt = LocalDateTime.now()))
        return account
    }
    private fun school(): School {
        val school = schools.saveAndFlush(School(name = "Signup ${UUID.randomUUID()}"))
        domains.saveAndFlush(SchoolEmailDomain(school = school, domain = "u${school.id}.ac.kr"))
        return school
    }
    private fun address(school: School) = "student@u${school.id}.ac.kr"
    private fun command(account: Account, school: School, proof: String, email: String = address(school)) =
        AccountProfileCommand(AccountType.KUSBF,"학생",email,school.id,"2026${account.id}",ProfileGender.FEMALE,"010"+account.id!!.toString().padStart(8,'0'),proof)

    @Test fun pendingAccountCanVerifyBeforeProfileAndAdoptProofExactlyOnce() {
        val account = pending(); val school = school()
        mvc.perform(post("/api/accounts/onboarding/school-email-verifications").header("Authorization","Bearer ${jwt.generateAccessToken(account.id!!)}")
            .contentType(MediaType.APPLICATION_JSON).content("""{"schoolId":${school.id},"email":"${address(school)}"}"""))
            .andExpect(status().isAccepted)
        val proof = proofs.findFirstByAccountIdOrderByCreatedAtDesc(account.id!!).orElseThrow()
        mvc.perform(post("/api/accounts/onboarding/school-email-verifications/${proof.id}/confirm").header("Authorization","Bearer ${jwt.generateAccessToken(account.id!!)}")
            .contentType(MediaType.APPLICATION_JSON).content("""{"code":"$code"}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.verified").value(true))
        assertThat(accounts.findById(account.id!!).orElseThrow().status).isEqualTo(AccountStatus.PENDING_PROFILE)
        assertThat(profiles.existsById(account.id!!)).isFalse()
        val profile = accountService.completeProfile(account.id!!,command(account,school,proof.id))
        assertThat(profile.account.universityVerificationStatus).isEqualTo(UniversityVerificationStatus.VERIFIED)
        assertThat(proofs.findById(proof.id).orElseThrow().consumedAt).isNotNull()
        assertThatThrownBy { verification.confirmSignup(account.id!!,proof.id,code) }.isInstanceOf(RuntimeException::class.java)
    }

    @Test fun unverifiedExpiredForeignOrChangedSchoolEmailProofCannotBeAdopted() {
        val account = pending(); val other = pending(); val school = school(); val otherSchool = school()
        val started = verification.startSignup(account.id!!,school.id!!,address(school))
        assertThatThrownBy { verification.confirmSignup(other.id!!,started.challengeId,code) }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy { accountService.completeProfile(account.id!!,command(account,school,started.challengeId)) }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy { verification.confirmSignup(account.id!!,started.challengeId,if(code=="000000")"111111" else "000000") }.isInstanceOf(RuntimeException::class.java)
        assertThat(proofs.findById(started.challengeId).orElseThrow().failedAttempts).isEqualTo(1)
        verification.confirmSignup(account.id!!,started.challengeId,code)
        assertThatThrownBy { accountService.completeProfile(other.id!!,command(other,school,started.challengeId)) }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy { accountService.completeProfile(account.id!!,command(account,otherSchool,started.challengeId)) }.isInstanceOf(RuntimeException::class.java)
        assertThatThrownBy { accountService.completeProfile(account.id!!,command(account,school,started.challengeId,"different@university.ac.kr")) }.isInstanceOf(RuntimeException::class.java)
        val expired = proofs.findById(started.challengeId).orElseThrow()
        expired.expiresAt = LocalDateTime.now().minusSeconds(1)
        proofs.saveAndFlush(expired)
        assertThat(verification.signupProofStatus(account.id!!,started.challengeId).verified).isFalse()
        assertThatThrownBy { accountService.completeProfile(account.id!!,command(account,school,started.challengeId)) }.isInstanceOf(RuntimeException::class.java)
        assertThat(profiles.existsById(account.id!!)).isFalse()
    }

    @Test fun mailLinkOnlyVerifiesPendingProofUntilTheSameSignupCompletes() {
        val account = pending(); val school = school()
        val started = verification.startSignup(account.id!!,school.id!!,address(school))
        assertThat(verification.activate(link.substringAfter("token=")).signupPending).isTrue()
        assertThat(verification.signupProofStatus(account.id!!,started.challengeId).verified).isTrue()
        assertThat(accounts.findById(account.id!!).orElseThrow().universityVerificationStatus).isEqualTo(UniversityVerificationStatus.NOT_VERIFIED)
        assertThat(accountService.completeProfile(account.id!!,command(account,school,started.challengeId)).account.universityVerificationStatus).isEqualTo(UniversityVerificationStatus.VERIFIED)
    }

    @Test fun senderDomainAndRateLimitsRemainEnforcedAndAnonymousCallsAreRejected() {
        val account = pending(); val school = school()
        mvc.perform(post("/api/accounts/onboarding/school-email-verifications").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isUnauthorized)
        assertThatThrownBy { verification.startSignup(account.id!!,school.id!!,address(school)+".evil.com") }.isInstanceOf(RuntimeException::class.java)
        whenever(sender.isConfigured()).thenReturn(false)
        assertThatThrownBy { verification.startSignup(account.id!!,school.id!!,address(school)) }.isInstanceOf(SchoolEmailVerificationUnavailableException::class.java)
        whenever(sender.isConfigured()).thenReturn(true)
        verification.startSignup(account.id!!,school.id!!,address(school))
        settings.schoolEmailVerification.maxRequestsPerDay = 1
        assertThatThrownBy { verification.startSignup(account.id!!,school.id!!,address(school)) }.isInstanceOf(RuntimeException::class.java)
    }
}
