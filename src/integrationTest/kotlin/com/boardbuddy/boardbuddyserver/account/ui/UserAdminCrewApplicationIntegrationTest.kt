package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.UserAdminService
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = ["boardbuddy.features.crew-school-verification-enforced=true"])
@AutoConfigureMockMvc
class UserAdminCrewApplicationIntegrationTest {
    @Autowired lateinit var passes: com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var applications: MembershipApplicationRepository
    @Autowired lateinit var crewService: com.boardbuddy.boardbuddyserver.crew.application.CrewService
    @Autowired lateinit var service: UserAdminService
    @MockitoBean lateinit var developerAccess: SchoolManagementDeveloperAccess

    @Test
    fun developerSeesPendingApplicationAndCanApproveWithoutMembershipOrSchoolVerification() {
        val developer = developer()
        val user = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val application = application(user)
        val url = "/api/admin/users/${user.id}/crew-applications/${application.id}/approve"
        mvc.perform(get("/api/admin/users").param("query", user.id.toString()).header("Authorization", bearer(developer)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data[0].platformAdmin").value(false))
            .andExpect(jsonPath("$.data[0].isPlatformAdmin").doesNotExist())
            .andExpect(jsonPath("$.data[0].crewApplications[0].applicationId").value(application.id))
            .andExpect(jsonPath("$.data[0].crewApplications[0].status").value("PENDING"))
            .andExpect(jsonPath("$.data[0].crewApplications[0].crewName").value(application.crew.name))
            .andExpect(jsonPath("$.data[0].crewApplications[0].crewJoinable").value(true))
        mvc.perform(patch(url).header("Authorization", bearer(developer)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.crewApplications[0].status").value("APPROVED"))
            .andExpect(jsonPath("$.data.crewApplications[0].processedAt").isNotEmpty)
            .andExpect(jsonPath("$.data.crewMemberships[0].role").value("CREW_MEMBER"))
            .andExpect(jsonPath("$.data.crewMemberships[0].crewManager").value(false))
            .andExpect(jsonPath("$.data.crewMemberships[0].isCrewManager").doesNotExist())
            .andExpect(jsonPath("$.data.universityVerificationStatus").value("NOT_VERIFIED"))
        mvc.perform(patch(url).header("Authorization", bearer(developer))).andExpect(status().isBadRequest)
        assertThat(memberships.findAllByAccountIdAndStatus(user.id!!, CrewMembershipStatus.ACTIVE)).hasSize(1)
        val admitted = memberships.findAllByAccountIdAndStatus(user.id!!, CrewMembershipStatus.ACTIVE).single()
        val pass = passes.findAllByMembershipIdOrderByStartsOnDesc(admitted.id!!).single()
        assertThat(pass.name).isEqualTo("풀상주권")
        assertThat(pass.totalNights).isNull()
        val saved = applications.findById(application.id!!).orElseThrow()
        assertThat(saved.status).isEqualTo(MembershipApplicationStatus.APPROVED)
        assertThat(saved.processedByMembership).isNull()
    }

    @Test
    fun platformAdminCannotReadUsersOrApproveAndApplicationCannotBeAppliedToAnotherUser() {
        val developer = developer()
        val user = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val application = application(user)
        val other = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = true))
        mvc.perform(get("/api/admin/users").header("Authorization", bearer(other))).andExpect(status().isForbidden)
        mvc.perform(patch("/api/admin/users/${user.id}/crew-applications/${application.id}/approve")
            .header("Authorization", bearer(other))).andExpect(status().isForbidden)
        mvc.perform(patch("/api/admin/users/${other.id}/crew-applications/${application.id}/approve")
            .header("Authorization", bearer(developer))).andExpect(status().isNotFound)
        assertThat(applications.findById(application.id!!).orElseThrow().status).isEqualTo(MembershipApplicationStatus.PENDING)
    }

    @Test
    fun concurrentDeveloperApprovalsForDifferentCrewsCreateOnlyOneActiveMembership() {
        val developer = developer()
        val user = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val pending = listOf(application(user), application(user))
        val start = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val futures = pending.map { application -> executor.submit(Callable {
                check(start.await(5, TimeUnit.SECONDS))
                runCatching { service.approveCrewApplication(developer.id!!, user.id!!, application.id!!) }
            }) }
            start.countDown()
            val results = futures.map { it.get(15, TimeUnit.SECONDS) }
            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(results.single { it.isFailure }.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
        }
        assertThat(memberships.findAllByAccountIdAndStatus(user.id!!, CrewMembershipStatus.ACTIVE)).hasSize(1)
        assertThat(applications.findAllByAccountOrderByCreatedAtDesc(user).map { it.status })
            .containsExactlyInAnyOrder(MembershipApplicationStatus.APPROVED, MembershipApplicationStatus.PENDING)
    }

    @Test
    fun concurrentWithdrawalAndDeveloperApprovalLeaveConsistentMembershipAndApplicationState() {
        val developer = developer()
        val user = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val pending = application(user)
        val start = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val approve = executor.submit(Callable {
                check(start.await(5, TimeUnit.SECONDS))
                runCatching { service.approveCrewApplication(developer.id!!, user.id!!, pending.id!!) }
            })
            val cancel = executor.submit(Callable {
                check(start.await(5, TimeUnit.SECONDS))
                runCatching { crewService.withdrawApplication(user.id!!, pending.id!!) }
            })
            start.countDown()
            val results = listOf(approve.get(15, TimeUnit.SECONDS), cancel.get(15, TimeUnit.SECONDS))
            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(results.single { it.isFailure }.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
        }
        val status = applications.findById(pending.id!!).orElseThrow().status
        assertThat(status).isIn(MembershipApplicationStatus.APPROVED, MembershipApplicationStatus.CANCELED)
        assertThat(memberships.findAllByAccountIdAndStatus(user.id!!, CrewMembershipStatus.ACTIVE))
            .hasSize(if (status == MembershipApplicationStatus.APPROVED) 1 else 0)
    }

    private fun developer(): Account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE)).also {
        whenever(developerAccess.isDeveloper(it.id)).thenReturn(true)
    }
    private fun application(user: Account): MembershipApplication {
        val crew = crews.saveAndFlush(CoreCrew(name = "Developer-${UUID.randomUUID()}", status = CrewStatus.ACTIVE,
            dailyCapacity = 1, capacityLimited = false,
            reservationPeriodLimitDays = 0, crewPin = "0123", crewPinHash = "unused-for-existing-application"))
        return applications.saveAndFlush(MembershipApplication(account = user, crew = crew, status = MembershipApplicationStatus.PENDING))
    }
    private fun bearer(account: Account) = "Bearer ${jwt.generateAccessToken(account.id)}"

    companion object {
        private val mysql = IntegrationMySql("developer_members")
        @JvmStatic @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
}
