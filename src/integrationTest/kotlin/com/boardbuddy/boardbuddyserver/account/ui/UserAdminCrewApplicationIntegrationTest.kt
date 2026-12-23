package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.UserAdminService
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.event.domain.*
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import org.springframework.http.MediaType
import java.time.LocalDateTime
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

    @Autowired lateinit var schools: SchoolRepository
    @Autowired lateinit var groups: EventOrganizerGroupRepository
    @Autowired lateinit var events: EventRepository

    @Test
    fun unmanagedCrewAdmitsEventApplicantsUntilDeveloperAssignsCaptain() {
        val operator = developer()
        val user = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val other = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val school = schools.saveAndFlush(School(name = "School-${UUID.randomUUID()}"))
        val name = "Crew-${UUID.randomUUID()}"
        val entry = """{"name":" $name ","schoolId":${school.id}}"""
        fun register(actor: Account, body: String) = mvc.perform(post("/api/admin/crews/unmanaged")
            .header("Authorization", bearer(actor)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"crews":[$body]}"""))
        register(user, entry).andExpect(status().isForbidden)
        register(operator, """{"name":"  "}""").andExpect(status().isBadRequest)
        register(operator, "$entry,$entry").andExpect(status().isOk)
            .andExpect(jsonPath("$.data.length()").value(1))
            .andExpect(jsonPath("$.data[0].unmanaged").value(true))
            .andExpect(jsonPath("$.data[0].seasonHouseActive").value(false))
        register(operator, entry).andExpect(jsonPath("$.data.length()").value(0))
        val crew = crews.findAll().single { it.name == name }
        assertThat(crew.requestedBy).isNull()
        assertThat(memberships.findAllByCrewAndStatus(crew, CrewMembershipStatus.ACTIVE)).isEmpty()
        mvc.perform(get("/api/crews/discover").param("query", name).header("Authorization", bearer(user)))
            .andExpect(jsonPath("$.data[0].unmanaged").value(true))
        val event = events.saveAndFlush(Event(title = "School event", startsAt = LocalDateTime.now().plusDays(2),
            capacity = 10, status = EventStatus.OPEN, visibilityType = VisibilityType.PUBLIC, joinPolicy = JoinPolicy.INSTANT,
            kusbfAssociated = true, createdByUserId = operator.id!!,
            organizerGroup = groups.saveAndFlush(EventOrganizerGroup(name = "Hosts"))))
        fun joinEvent() = mvc.perform(post("/api/events/${event.id}/join").header("Authorization", bearer(user)))
        joinEvent().andExpect(status().isForbidden)
        fun apply(actor: Account) = mvc.perform(post("/api/crews/${crew.id}/applications")
            .header("Authorization", bearer(actor)).contentType(MediaType.APPLICATION_JSON).content("{}"))
        apply(user).andExpect(status().isCreated).andExpect(jsonPath("$.data.status").value("JOINED"))
        apply(user).andExpect(status().isBadRequest)
        val member = memberships.findByAccountAndStatus(user, CrewMembershipStatus.ACTIVE).orElseThrow()
        assertThat(member.role).isEqualTo(CrewRole.CREW_MEMBER)
        assertThat(passes.findAllByMembershipIdOrderByStartsOnDesc(member.id!!)).isEmpty()
        for (path in listOf("crews", "operations/crews")) {
            mvc.perform(get("/api/$path/${crew.id}/members").header("Authorization", bearer(user)))
                .andExpect(status().isForbidden)
        }
        joinEvent().andExpect(status().isCreated).andExpect(jsonPath("$.data.status").value("JOINED"))
        fun changeRole(actor: Account, role: String) = mvc.perform(patch("/api/admin/users/${user.id}/crews/${crew.id}/role")
            .header("Authorization", bearer(actor)).contentType(MediaType.APPLICATION_JSON).content("""{"role":"$role"}"""))
        changeRole(user, "CREW_CAPTAIN").andExpect(status().isForbidden)
        changeRole(operator, "CREW_MANAGER").andExpect(status().isBadRequest)
        changeRole(operator, "CREW_CAPTAIN").andExpect(status().isOk)
            .andExpect(jsonPath("$.data.crewMemberships[0].unmanaged").value(false))
            .andExpect(jsonPath("$.data.crewMemberships[0].role").value("CREW_CAPTAIN"))
        assertThat(memberships.findById(member.id!!).orElseThrow().managerAccess).isTrue()
        register(operator, entry).andExpect(jsonPath("$.data.length()").value(0))
        apply(other).andExpect(jsonPath("$.data.status").value("PENDING"))
        joinEvent().andExpect(jsonPath("$.data.status").value("JOINED"))
    }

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
