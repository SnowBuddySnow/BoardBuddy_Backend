package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.crew.application.CrewService
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest
@AutoConfigureMockMvc
class CrewAutoJoinIntegrationTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var profiles: AccountProfileRepository
    @Autowired lateinit var schools: SchoolRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var applications: MembershipApplicationRepository
    @Autowired lateinit var service: CrewService

    @Test
    fun managerCanEnablePolicyAndVerifiedStudentJoinsThroughTheApi() {
        val (student, crew) = fixture()
        val manager = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        memberships.saveAndFlush(CrewMembership(account = manager, crew = crew, role = CrewRole.CREW_MANAGER,
            status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))
        mvc.perform(patch("/api/crews/${crew.id}/info").header("Authorization", bearer(manager))
            .contentType(MediaType.APPLICATION_JSON).content("""{"verifiedSchoolAutoJoinEnabled":true}"""))
            .andExpect(status().isOk)
        mvc.perform(get("/api/crews/${crew.id}").header("Authorization", bearer(student)))
            .andExpect(status().isForbidden)
        apply(student, crew).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.status").value("JOINED"))
            .andExpect(jsonPath("$.data.crewId").value(crew.id))
        mvc.perform(get("/api/crews/${crew.id}").header("Authorization", bearer(student)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.verifiedSchoolAutoJoinEnabled").value(true))
            .andExpect(jsonPath("$.data.crewPin").doesNotExist())
        assertThat(memberships.findByAccountAndStatus(student, CrewMembershipStatus.ACTIVE).orElseThrow().role)
            .isEqualTo(CrewRole.CREW_MEMBER)
        val audit = applications.findAllByAccountOrderByCreatedAtDesc(student).single()
        assertThat(audit.status).isEqualTo(MembershipApplicationStatus.APPROVED)
        assertThat(audit.processedAt).isNotNull()
        apply(student, crew).andExpect(status().isBadRequest)
    }

    @Test
    fun unverifiedStudentFallsBackToReviewAndCanBeManuallyApproved() {
        val (student, crew) = fixture(UniversityVerificationStatus.NOT_VERIFIED, autoJoin = true)
        crew.schoolVerificationRequired = true
        crews.saveAndFlush(crew)
        apply(student, crew).andExpect(status().isCreated).andExpect(jsonPath("$.data.status").value("PENDING"))
        val pending = applications.findAllByAccountOrderByCreatedAtDesc(student).single()
        assertThat(memberships.findByAccountAndStatus(student, CrewMembershipStatus.ACTIVE)).isEmpty()
        val captain = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        memberships.saveAndFlush(CrewMembership(account = captain, crew = crew, role = CrewRole.CREW_CAPTAIN,
            status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))
        mvc.perform(post("/api/crews/${crew.id}/applications/${pending.id}/approve")
            .header("Authorization", bearer(captain)).contentType(MediaType.APPLICATION_JSON).content("""{"decision":1}"""))
            .andExpect(status().isOk)
        assertThat(memberships.findByAccountAndStatus(student, CrewMembershipStatus.ACTIVE)).isPresent()
        assertThat(applications.findById(pending.id!!).orElseThrow().status).isEqualTo(MembershipApplicationStatus.APPROVED)
    }

    @Test
    fun defaultPauseAllowsUnverifiedApplicationAndApprovalForEverySchoolDespiteSavedRequirements() {
        val (student, crew) = fixture(UniversityVerificationStatus.NOT_VERIFIED, autoJoin = false)
        crew.schoolVerificationRequired = true
        crews.saveAndFlush(crew)
        val (_, anotherSchoolCrew) = fixture(UniversityVerificationStatus.NOT_VERIFIED, autoJoin = false)
        anotherSchoolCrew.schoolVerificationRequired = true
        crews.saveAndFlush(anotherSchoolCrew)
        mvc.perform(get("/api/crews/${crew.id}").header("Authorization", bearer(student)))
            .andExpect(status().isForbidden)
        mvc.perform(get("/api/crews/discover").header("Authorization", bearer(student)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data[*].schoolVerificationRequired", org.hamcrest.Matchers.everyItem(org.hamcrest.Matchers.`is`(false))))
        apply(student, crew).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.status").value("PENDING"))
        val pending = applications.findAllByAccountOrderByCreatedAtDesc(student).single()
        val manager = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        memberships.saveAndFlush(CrewMembership(account = manager, crew = crew, role = CrewRole.CREW_MANAGER,
            status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))
        mvc.perform(post("/api/crews/${crew.id}/applications/${pending.id}/approve")
            .header("Authorization", bearer(manager)).contentType(MediaType.APPLICATION_JSON).content("""{"decision":1}"""))
            .andExpect(status().isOk)
        assertThat(memberships.findByAccountAndStatus(student, CrewMembershipStatus.ACTIVE)).isPresent()
        assertThat(accounts.findById(student.id!!).orElseThrow().universityVerificationStatus)
            .isEqualTo(UniversityVerificationStatus.NOT_VERIFIED)
        assertThat(crews.findById(crew.id!!).orElseThrow().schoolVerificationRequired).isTrue()
        mvc.perform(get("/api/crews/${crew.id}").header("Authorization", bearer(student)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.schoolVerificationRequired").value(false))
            .andExpect(jsonPath("$.data.schoolVerificationEnforcementEnabled").value(false))
            .andExpect(jsonPath("$.data.configuredSchoolVerificationRequired").value(true))
    }

    @Test
    fun verificationAtAnotherSchoolDoesNotAutoAdmit() {
        val (student, crew) = fixture(autoJoin = true)
        val profile = profiles.findByAccount(student).orElseThrow()
        profile.school = schools.saveAndFlush(School(name = "Other-${UUID.randomUUID()}"))
        profiles.saveAndFlush(profile)
        apply(student, crew).andExpect(status().isCreated).andExpect(jsonPath("$.data.status").value("PENDING"))
        assertThat(memberships.findByAccountAndStatus(student, CrewMembershipStatus.ACTIVE)).isEmpty()
    }

    @Test
    fun concurrentJoinsToDifferentCrewsProduceOnlyOneActiveMembership() {
        val (student, firstCrew) = fixture(autoJoin = true)
        val secondCrew = crews.saveAndFlush(crew(firstCrew.affiliatedSchool!!, true))
        val start = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val futures = listOf(firstCrew, secondCrew).map { target ->
                executor.submit(Callable {
                    check(start.await(5, TimeUnit.SECONDS))
                    runCatching { service.apply(student.id!!, target.id!!, "0123") }
                })
            }
            start.countDown()
            val results = futures.map { it.get(15, TimeUnit.SECONDS) }
            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(results.single { it.isSuccess }.getOrThrow().status).isEqualTo(CrewService.JoinStatus.JOINED)
            assertThat(results.single { it.isFailure }.exceptionOrNull()).hasMessage("Account already belongs to a crew")
        }
        assertThat(memberships.findAllByAccountIdAndStatus(student.id!!, CrewMembershipStatus.ACTIVE)).hasSize(1)
    }

    private fun fixture(status: UniversityVerificationStatus = UniversityVerificationStatus.VERIFIED,
                        autoJoin: Boolean = false): Pair<Account, CoreCrew> {
        val school = schools.saveAndFlush(School(name = "School-${UUID.randomUUID()}"))
        val student = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, userType = AccountType.KUSBF,
            universityVerificationStatus = status))
        profiles.saveAndFlush(AccountProfile(account = student, displayName = "Student", school = school,
            gender = ProfileGender.FEMALE))
        return student to crews.saveAndFlush(crew(school, autoJoin))
    }

    private fun crew(school: School, autoJoin: Boolean) = CoreCrew(name = "Crew-${UUID.randomUUID()}",
        affiliatedSchool = school, status = CrewStatus.ACTIVE, verifiedSchoolAutoJoinEnabled = autoJoin,
        dailyCapacity = 1, capacityLimited = false, reservationPeriodLimitDays = 0, crewPin = "0123", crewPinHash = PIN_HASH)

    private fun bearer(account: Account) = "Bearer ${jwt.generateAccessToken(account.id)}"

    private fun apply(account: Account, crew: CoreCrew) = mvc.perform(post("/api/crews/${crew.id}/applications")
        .header("Authorization", bearer(account)).contentType(MediaType.APPLICATION_JSON).content("""{"crewPIN":"0123"}"""))

    companion object {
        private val PIN_HASH = BCryptPasswordEncoder().encode("0123")!!
        private val mysql = IntegrationMySql("crew_auto_join")

        @JvmStatic @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = mysql.register(registry)

        @JvmStatic @AfterAll
        fun stopDatabase() = mysql.close()
    }
}
