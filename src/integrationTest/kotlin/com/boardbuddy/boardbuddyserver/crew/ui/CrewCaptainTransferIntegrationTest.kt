package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.application.CrewCaptainTransferService
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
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

@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
class CrewCaptainTransferIntegrationTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var members: CrewMembershipRepository
    @Autowired lateinit var service: CrewCaptainTransferService
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var deletion: com.boardbuddy.boardbuddyserver.account.application.AccountDeletionService

    private fun crew() = crews.saveAndFlush(CoreCrew(name = "Transfer-${UUID.randomUUID()}", status = CrewStatus.ACTIVE,
        dailyCapacity = 1, capacityLimited = false, reservationPeriodLimitDays = 0, crewPin = "1234", crewPinHash = "fixture"))
    private fun member(crew: CoreCrew, role: CrewRole = CrewRole.CREW_MEMBER, status: CrewMembershipStatus = CrewMembershipStatus.ACTIVE): Account {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        members.saveAndFlush(CrewMembership(account = account, crew = crew, role = role, status = status, joinedAt = LocalDateTime.now()))
        return account
    }
    private fun transfer(actor: Account, crew: CoreCrew, target: Account) = transferToId(actor, crew, target.id!!)
    private fun transferToId(actor: Account, crew: CoreCrew, targetId: Long) = mvc.perform(post("/api/crews/${crew.id}/captain/transfer")
        .header("Authorization", "Bearer ${jwt.generateAccessToken(actor.id)}")
        .contentType(MediaType.APPLICATION_JSON).content("""{"targetAccountId":${targetId}}"""))
    private fun role(account: Account) = members.findByAccountAndStatus(account, CrewMembershipStatus.ACTIVE).orElseThrow().role

    @Test fun captainTransfersToRegularMemberAndOldPrivilegesAreRevokedImmediately() {
        val c = crew(); val captain = member(c, CrewRole.CREW_CAPTAIN); val target = member(c); val other = member(c)
        transfer(captain, c, target).andExpect(status().isOk)
        assertThat(role(captain)).isEqualTo(CrewRole.CREW_MANAGER)
        assertThat(role(target)).isEqualTo(CrewRole.CREW_CAPTAIN)
        assertThat(members.findByAccountAndStatus(target, CrewMembershipStatus.ACTIVE).orElseThrow().managerAccess).isTrue()
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM manager_action_logs WHERE manager_account_id=? AND target_account_id=? AND action_type='CREW_CAPTAIN_TRANSFERRED'", Int::class.java, captain.id, target.id)).isEqualTo(1)
        transfer(captain, c, other).andExpect(status().isForbidden)
        mvc.perform(post("/api/crews/${c.id}/managers/${other.id}").header("Authorization", "Bearer ${jwt.generateAccessToken(captain.id)}"))
            .andExpect(status().isForbidden)
        transfer(target, c, captain).andExpect(status().isOk)
        assertThat(role(captain)).isEqualTo(CrewRole.CREW_CAPTAIN)
    }

    @Test fun rejectsSelfOutsiderInactiveAccountAndNonCaptainsWithoutChangingRoles() {
        val c = crew(); val captain = member(c, CrewRole.CREW_CAPTAIN); val manager = member(c, CrewRole.CREW_MANAGER)
        val inactive = member(c); accounts.saveAndFlush(inactive.apply { status = AccountStatus.PENDING_PROFILE })
        val left = member(c, status = CrewMembershipStatus.LEFT); val outsider = member(crew())
        transfer(captain, c, captain).andExpect(status().isBadRequest)
        transfer(manager, c, captain).andExpect(status().isForbidden)
        transferToId(manager, c, Long.MAX_VALUE).andExpect(status().isForbidden)
        transferToId(captain, c, Long.MAX_VALUE).andExpect(status().isNotFound)
        transfer(captain, c, outsider).andExpect(status().isNotFound)
        transfer(captain, c, left).andExpect(status().isNotFound)
        transfer(captain, c, inactive).andExpect(status().isForbidden)
        mvc.perform(post("/api/crews/${c.id}/captain/transfer").contentType(MediaType.APPLICATION_JSON)
            .content("""{"targetAccountId":${manager.id}}""")).andExpect(status().isUnauthorized)
        assertThat(role(captain)).isEqualTo(CrewRole.CREW_CAPTAIN)
        assertThat(role(manager)).isEqualTo(CrewRole.CREW_MANAGER)
    }

    @Test fun concurrentTransfersCommitExactlyOneCaptainAndOneAudit() {
        val c = crew(); val captain = member(c, CrewRole.CREW_CAPTAIN); val targets = listOf(member(c), member(c, CrewRole.CREW_MANAGER))
        val start = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val futures = targets.map { target -> executor.submit(Callable {
                check(start.await(5, TimeUnit.SECONDS))
                runCatching { service.transfer(captain.id!!, c.id!!, target.id!!) }
            }) }
            start.countDown()
            assertThat(futures.map { it.get(15, TimeUnit.SECONDS) }.count { it.isSuccess }).isEqualTo(1)
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM crew_memberships WHERE crew_id=? AND status='ACTIVE' AND role='CREW_CAPTAIN'", Int::class.java, c.id)).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM manager_action_logs WHERE manager_account_id=? AND action_type='CREW_CAPTAIN_TRANSFERRED'", Int::class.java, captain.id)).isEqualTo(1)
        assertThat(role(captain)).isEqualTo(CrewRole.CREW_MANAGER)
    }

    @Test fun racingRecipientErasureCannotLeaveTheCrewWithoutAnActiveCaptain() {
        repeat(4) {
            val c = crew(); val captain = member(c, CrewRole.CREW_CAPTAIN); val target = member(c)
            val start = CountDownLatch(1)
            Executors.newFixedThreadPool(2).use { executor ->
                val transfer = executor.submit(Callable { check(start.await(5, TimeUnit.SECONDS)); runCatching { service.transfer(captain.id!!, c.id!!, target.id!!) } })
                val erase = executor.submit(Callable { check(start.await(5, TimeUnit.SECONDS)); runCatching { deletion.deleteForFreshSignup(target.id!!) } })
                start.countDown()
                val outcomes = listOf(transfer.get(15, TimeUnit.SECONDS), erase.get(15, TimeUnit.SECONDS))
                assertThat(outcomes.count { it.isSuccess }).isEqualTo(1)
            }
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM crew_memberships m JOIN accounts a ON a.id=m.account_id WHERE m.crew_id=? AND m.status='ACTIVE' AND m.role='CREW_CAPTAIN' AND a.status='ACTIVE'", Int::class.java, c.id)).isEqualTo(1)
        }
    }

    companion object {
        private val mysql = IntegrationMySql("captain_transfer")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
}
