package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.application.CrewAdminService
import com.boardbuddy.boardbuddyserver.crew.application.CrewInvitationService
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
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
class CrewCreationIntegrationTest {
    @Autowired lateinit var passes: com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var creation: CrewAdminService
    @Autowired lateinit var invitations: CrewInvitationService

    @Test
    fun ordinaryAccountCreatesOperationalCrewAndImmediatelyUsesCaptainTools() {
        val account = account()
        val name = "Crew-${UUID.randomUUID()}"
        create(account, name).andExpect(status().isCreated)
            .andExpect(jsonPath("$.code").value(201))
            .andExpect(jsonPath("$.data.status").value("ACTIVE"))
            .andExpect(jsonPath("$.data.approvalStatus").value("APPROVED"))
            .andExpect(jsonPath("$.data.schoolId").doesNotExist())
            .andExpect(jsonPath("$.data.reviewedByAccountId").doesNotExist())
        val membership = memberships.findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE).orElseThrow()
        assertThat(membership.role).isEqualTo(CrewRole.CREW_CAPTAIN)
        assertThat(membership.managerAccess).isTrue()
        val pass = passes.findAllByMembershipIdOrderByStartsOnDesc(membership.id!!).single()
        assertThat(pass.name).isEqualTo("풀상주권")
        assertThat(pass.totalNights).isNull()
        val crew = crews.findById(membership.crew.id!!).orElseThrow()
        assertThat(crew.name).isEqualTo(name)
        assertThat(crew.isSeasonHouseActive()).isFalse()
        assertThat(crew.isKusbfAssociated()).isFalse()
        assertThat(crew.reviewedAt).isNull()
        assertThat(BCryptPasswordEncoder().matches(crew.crewPin, crew.crewPinHash)).isTrue()
        mvc.perform(get("/api/users/me").header("Authorization", bearer(account)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.role").value("CREW_CAPTAIN"))
            .andExpect(jsonPath("$.data.crew.crewId").value(crew.id))
        mvc.perform(get("/api/crews/${crew.id}").header("Authorization", bearer(account)))
            .andExpect(status().isOk)
        mvc.perform(get("/api/operations/context").header("Authorization", bearer(account)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.permissions", org.hamcrest.Matchers.hasItem("CREW_MEMBERS_MANAGE")))
        mvc.perform(post("/api/crews/${crew.id}/invitations").header("Authorization", bearer(account))
            .contentType(MediaType.APPLICATION_JSON).content("""{"expiresInHours":24,"maxUses":10}"""))
            .andExpect(status().isOk)
        create(account, "Second-${UUID.randomUUID()}").andExpect(status().isBadRequest)
        assertThat(crews.findAllByRequestedBy(account)).hasSize(1)
    }

    @Test
    fun anonymousInactiveAndInvalidRequestsCannotCreateCrews() {
        mvc.perform(post("/api/admin/crews").contentType(MediaType.APPLICATION_JSON).content("""{"name":"Crew"}"""))
            .andExpect(status().isUnauthorized)
        val pending = accounts.saveAndFlush(Account())
        create(pending, "Pending").andExpect(status().isForbidden)
        assertThat(crews.findAllByRequestedBy(pending)).isEmpty()
        val active = account()
        create(active, " ").andExpect(status().isBadRequest)
        assertThat(crews.findAllByRequestedBy(active)).isEmpty()
        assertThat(memberships.findByAccountAndStatus(active, CrewMembershipStatus.ACTIVE)).isEmpty()
    }

    @Test
    fun concurrentCreationLeavesOnlyOneCrewAndCaptainMembership() {
        val account = account()
        race(
            { creation.create(account.id!!, command("First-${UUID.randomUUID()}")) },
            { creation.create(account.id!!, command("Second-${UUID.randomUUID()}")) }
        )
        assertThat(crews.findAllByRequestedBy(account)).hasSize(1)
        assertThat(memberships.findAllByAccountIdAndStatus(account.id!!, CrewMembershipStatus.ACTIVE)).hasSize(1)
    }

    @Test
    fun creationAndInstantJoiningShareTheSingleMembershipGuard() {
        val account = account()
        val target = crews.saveAndFlush(CoreCrew(
            name = "Join-${UUID.randomUUID()}", status = CrewStatus.ACTIVE,
            inviteLinkAutoJoinEnabled = true, crewPin = "0123", crewPinHash = BCryptPasswordEncoder().encode("0123")!!
        ))
        val captain = account()
        memberships.saveAndFlush(CrewMembership(account = captain, crew = target, role = CrewRole.CREW_CAPTAIN,
            status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))
        val token = invitations.create(captain.id!!, target.id!!, 24, 10).token
        race(
            { creation.create(account.id!!, command("Create-${UUID.randomUUID()}")) },
            { invitations.accept(account.id!!, token) }
        )
        assertThat(memberships.findAllByAccountIdAndStatus(account.id!!, CrewMembershipStatus.ACTIVE)).hasSize(1)
    }

    private fun race(first: () -> Any, second: () -> Any) {
        val start = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val futures = listOf(first, second).map { action ->
                executor.submit(Callable {
                    check(start.await(5, TimeUnit.SECONDS))
                    runCatching { action() }
                })
            }
            start.countDown()
            val results = futures.map { it.get(20, TimeUnit.SECONDS) }
            assertThat(results.count { it.isSuccess }).isEqualTo(1)
        }
    }

    private fun account() = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
    private fun bearer(account: Account) = "Bearer ${jwt.generateAccessToken(account.id)}"
    private fun command(name: String) = CrewAdminService.CreateCrewCommand(name, null)
    private fun create(account: Account, name: String) = mvc.perform(post("/api/admin/crews")
        .header("Authorization", bearer(account)).contentType(MediaType.APPLICATION_JSON)
        .content("""{"name":"$name"}"""))

    companion object {
        private val mysql = IntegrationMySql("crew_creation")
        @JvmStatic @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
}
