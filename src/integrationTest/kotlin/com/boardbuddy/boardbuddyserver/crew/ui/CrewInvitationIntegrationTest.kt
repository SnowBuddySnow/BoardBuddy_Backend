package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.SchoolEmailVerified
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.*
import com.boardbuddy.boardbuddyserver.crew.application.*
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
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false", "boardbuddy.features.crew-school-verification-enforced=true"])
@AutoConfigureMockMvc
class CrewInvitationIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("crew_invitations")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var applications: MembershipApplicationRepository
    @Autowired lateinit var invitations: CrewInvitationRepository
    @Autowired lateinit var service: CrewInvitationService
    @Autowired lateinit var crewService: CrewService
    @Autowired lateinit var schools: SchoolRepository
    @Autowired lateinit var profiles: AccountProfileRepository
    @Autowired lateinit var phones: VerifiedPhoneIdentityRepository
    @Autowired lateinit var tx: PlatformTransactionManager
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var json: ObjectMapper

    data class Setup(val captain: Long, val crew: Long)
    private fun account(status: AccountStatus = AccountStatus.ACTIVE) = accounts.saveAndFlush(Account(status = status)).id!!
    private fun setup(): Setup = TransactionTemplate(tx).execute {
        val captain = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val crew = crews.saveAndFlush(CoreCrew(name = "Fixture ${UUID.randomUUID().toString().take(8)}", status = CrewStatus.ACTIVE,
            approvalStatus = CrewApprovalStatus.APPROVED, dailyCapacity = 1, capacityLimited = false, reservationPeriodLimitDays = 0,
            crewPin = "1234", crewPinHash = org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder().encode("1234")!!))
        memberships.saveAndFlush(CrewMembership(account = captain, crew = crew, role = CrewRole.CREW_CAPTAIN,
            status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()).apply { updateManagerAccess(true) })
        Setup(captain.id!!, crew.id!!)
    }!!
    private fun accept(id: Long, token: String) = mvc.perform(post("/api/crew-invitations/accept")
        .header("Authorization", "Bearer ${jwt.generateAccessToken(id)}")
        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf("token" to token))))
    private fun preview(token: String) = mvc.perform(post("/api/public/crew-invitations/preview")
        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf("token" to token))))
    private fun count(setup: Setup) = jdbc.queryForObject("SELECT use_count FROM crew_invitations WHERE crew_id=? ORDER BY created_at DESC LIMIT 1", Int::class.java, setup.crew)

    @Test fun `fourteen day invitations retain the exact duration and reject longer lifetimes`() {
        val s = setup()
        val token = "Bearer ${jwt.generateAccessToken(s.captain)}"
        val response = mvc.perform(post("/api/crews/${s.crew}/invitations").header("Authorization", token)
            .contentType(MediaType.APPLICATION_JSON).content("""{"expiresInHours":336,"maxUses":2}"""))
            .andExpect(status().isOk).andReturn()
        val created = json.readTree(response.response.contentAsString).path("data")
        val id = created.path("invitation").path("id").asString()
        assertThat(jdbc.queryForObject("SELECT TIMESTAMPDIFF(HOUR, created_at, expires_at) FROM crew_invitations WHERE id=?", Int::class.java, id)).isEqualTo(336)
        preview(created.path("token").asString()).andExpect(status().isOk)
        mvc.perform(post("/api/crews/${s.crew}/invitations").header("Authorization", token)
            .contentType(MediaType.APPLICATION_JSON).content("""{"expiresInHours":337,"maxUses":2}"""))
            .andExpect(status().isBadRequest)
        mvc.perform(post("/api/crews/${s.crew}/invitations").header("Authorization", token)
            .contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isOk)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM crew_invitations WHERE crew_id=? AND TIMESTAMPDIFF(HOUR, created_at, expires_at)=72", Int::class.java, s.crew)).isEqualTo(1)
    }

    @Test fun `public preview exposes only the approved introduction and credentials are hash-only`() {
        val s = setup(); val invitation = service.create(s.captain, s.crew, 24, 10)
        val response = preview(invitation.token).andExpect(status().isOk).andExpect(header().string("Cache-Control", "no-store")).andReturn()
        val data = json.readTree(response.response.contentAsString).path("data")
        assertThat(data.propertyNames().asSequence().toSet()).containsExactlyInAnyOrder("crewName", "schoolName", "expiresAt", "approvalRequired")
        assertThat(data.path("approvalRequired").asBoolean()).isTrue()
        assertThat(jdbc.queryForObject("SELECT token_hash FROM crew_invitations WHERE id=?", String::class.java, invitation.invitation.id))
            .matches("[a-f0-9]{64}").isNotEqualTo(invitation.token)
        mvc.perform(get("/api/crews/${s.crew}/invitations")).andExpect(status().isUnauthorized)
        mvc.perform(post("/api/crews/${s.crew}/invitations").header("Authorization", "Bearer ${jwt.generateAccessToken(account())}")
            .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden)
        mvc.perform(post("/api/crew-invitations/accept").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(mapOf("token" to invitation.token)))).andExpect(status().isUnauthorized)
    }

    @Test fun `pending profiles cannot spend invitations or use the legacy PIN path`() {
        val s = setup(); val invitation = service.create(s.captain, s.crew, 24, 1); val user = account(AccountStatus.PENDING_PROFILE)
        accept(user, invitation.token).andExpect(status().isForbidden)
        mvc.perform(post("/api/crews/${s.crew}/applications").header("Authorization", "Bearer ${jwt.generateAccessToken(user)}")
            .contentType(MediaType.APPLICATION_JSON).content("{\"crewPIN\":\"1234\"}")).andExpect(status().isForbidden)
        assertThat(count(s)).isZero()
    }

    @Test fun `retrying the same invitation creates one application and consumes one use`() {
        val s = setup(); val invitation = service.create(s.captain, s.crew, 24, 1); val user = account()
        repeat(2) { accept(user, invitation.token).andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("PENDING")) }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM membership_applications WHERE account_id=? AND crew_id=?", Int::class.java, user, s.crew)).isEqualTo(1)
        assertThat(count(s)).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM crew_memberships WHERE account_id=?", Int::class.java, user)).isZero()
        for (suffix in listOf("", "/members", "/managers")) {
            mvc.perform(get("/api/crews/${s.crew}$suffix").header("Authorization", "Bearer ${jwt.generateAccessToken(user)}"))
                .andExpect(status().isForbidden)
        }
    }

    @Test fun `an existing application is reused and another active crew is never displaced`() {
        val s = setup(); val invitation = service.create(s.captain, s.crew, 24, 5); val user = account()
        TransactionTemplate(tx).executeWithoutResult { applications.saveAndFlush(MembershipApplication(account = accounts.getReferenceById(user), crew = crews.getReferenceById(s.crew), status = MembershipApplicationStatus.PENDING)) }
        accept(user, invitation.token).andExpect(status().isOk)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM membership_applications WHERE account_id=?", Int::class.java, user)).isEqualTo(1)
        val other = setup()
        accept(other.captain, invitation.token).andExpect(status().isForbidden)
        assertThat(count(s)).isEqualTo(1)
    }

    @Test fun `unconditional approval joins invitation links and crew search requests at once`() {
        val s = setup()
        val applicant = account()
        val invitation = service.create(s.captain, s.crew, 24, 1)
        fun setAutoJoin(actor: Long, enabled: Boolean) = mvc.perform(patch("/api/crews/${s.crew}/info")
            .header("Authorization", "Bearer ${jwt.generateAccessToken(actor)}")
            .contentType(MediaType.APPLICATION_JSON).content("""{"inviteLinkAutoJoinEnabled":$enabled}"""))

        setAutoJoin(applicant, true).andExpect(status().isForbidden)
        setAutoJoin(s.captain, true).andExpect(status().isOk)
        mvc.perform(get("/api/crews/${s.crew}").header("Authorization", "Bearer ${jwt.generateAccessToken(s.captain)}"))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.inviteLinkAutoJoinEnabled").value(true))
        preview(invitation.token).andExpect(status().isOk).andExpect(jsonPath("$.data.approvalRequired").value(false))

        // 무조건 승인 모드 also covers crew search, which no longer asks for a PIN.
        val searcher = account()
        mvc.perform(post("/api/crews/${s.crew}/applications").header("Authorization", "Bearer ${jwt.generateAccessToken(searcher)}")
            .contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isCreated).andExpect(jsonPath("$.data.status").value("JOINED"))
        accept(account(AccountStatus.PENDING_PROFILE), invitation.token).andExpect(status().isForbidden)
        accept(setup().captain, invitation.token).andExpect(status().isForbidden)

        repeat(2) {
            accept(applicant, invitation.token).andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("JOINED"))
        }
        assertThat(count(s)).isEqualTo(1)
        assertThat(jdbc.queryForList("SELECT status FROM membership_applications WHERE account_id=? AND crew_id=?",
            String::class.java, applicant, s.crew)).containsExactly("APPROVED")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM crew_memberships WHERE account_id=? AND crew_id=? AND status='ACTIVE' AND role='CREW_MEMBER' AND manager_access=0",
            Int::class.java, applicant, s.crew)).isEqualTo(1)
        accept(account(), invitation.token).andExpect(status().isNotFound)

        setAutoJoin(s.captain, false).andExpect(status().isOk)
        val next = service.create(s.captain, s.crew, 24, 1)
        preview(next.token).andExpect(status().isOk).andExpect(jsonPath("$.data.approvalRequired").value(true))
        accept(account(), next.token).andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("PENDING"))
    }

    @Test fun `closing join requests blocks crew search, keeps invitations and settles pending applicants`() {
        val s = setup()
        val captainToken = "Bearer ${jwt.generateAccessToken(s.captain)}"
        mvc.perform(patch("/api/crews/${s.crew}/info").header("Authorization", captainToken)
            .contentType(MediaType.APPLICATION_JSON).content("""{"inviteLinkAutoJoinEnabled":true}""")).andExpect(status().isOk)
        mvc.perform(patch("/api/crews/${s.crew}/info").header("Authorization", captainToken)
            .contentType(MediaType.APPLICATION_JSON).content("""{"inviteLinkAutoJoinEnabled":false}""")).andExpect(status().isOk)
        val waiting = account()
        mvc.perform(post("/api/crews/${s.crew}/applications").header("Authorization", "Bearer ${jwt.generateAccessToken(waiting)}")
            .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(jsonPath("$.data.status").value("PENDING"))
        val kept = service.create(s.captain, s.crew, 24, 5)
        mvc.perform(put("/api/crews/${s.crew}/join-requests").header("Authorization", "Bearer ${jwt.generateAccessToken(waiting)}")
            .contentType(MediaType.APPLICATION_JSON).content("""{"closed":true}""")).andExpect(status().isForbidden)
        mvc.perform(put("/api/crews/${s.crew}/join-requests").header("Authorization", captainToken)
            .contentType(MediaType.APPLICATION_JSON).content("""{"closed":true,"revokeInviteLinks":false,"approvePendingApplications":false}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.rejectedApplications").value(1)).andExpect(jsonPath("$.data.revokedInviteLinks").value(0))
        assertThat(jdbc.queryForList("SELECT status FROM membership_applications WHERE account_id=? AND crew_id=?", String::class.java, waiting, s.crew))
            .containsExactly("REJECTED")
        mvc.perform(post("/api/crews/${s.crew}/applications").header("Authorization", "Bearer ${jwt.generateAccessToken(account())}")
            .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().is4xxClientError)
        mvc.perform(get("/api/crews/${s.crew}").header("Authorization", captainToken))
            .andExpect(jsonPath("$.data.joinRequestsClosed").value(true)).andExpect(jsonPath("$.data.inviteLinkAutoJoinEnabled").value(false))
        // Invitation links still work while search requests are closed.
        accept(account(), kept.token).andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("PENDING"))
        mvc.perform(put("/api/crews/${s.crew}/join-requests").header("Authorization", captainToken)
            .contentType(MediaType.APPLICATION_JSON).content("""{"closed":true,"revokeInviteLinks":true,"approvePendingApplications":true}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.revokedInviteLinks").value(1)).andExpect(jsonPath("$.data.approvedApplications").value(1))
        preview(kept.token).andExpect(status().isNotFound)
    }

    @Test fun `expired revoked unknown and inactive invitations expose the same unavailable result`() {
        val s = setup(); val expired = service.create(s.captain, s.crew, 1, 2)
        jdbc.update("UPDATE crew_invitations SET expires_at=? WHERE id=?", LocalDateTime.now().minusMinutes(1), expired.invitation.id)
        val revoked = service.create(s.captain, s.crew, 1, 2)
        service.revoke(s.captain, s.crew, revoked.invitation.id)
        for (token in listOf(expired.token, revoked.token, "x".repeat(43), "x".repeat(42))) {
            preview(token).andExpect(status().isNotFound).andExpect(jsonPath("$.message").value("Invitation is unavailable"))
            accept(account(), token).andExpect(status().isNotFound)
        }
        val active = service.create(s.captain, s.crew, 1, 2)
        jdbc.update("UPDATE crews SET status='INACTIVE' WHERE id=?", s.crew)
        preview(active.token).andExpect(status().isNotFound)
        accept(account(), active.token).andExpect(status().isNotFound)
    }

    @Test fun `invitation acceptance retains explicit operator approval even when verified school auto-join is enabled`() {
        val s = setup(); val user = account()
        val invitation = service.create(s.captain, s.crew, 24, 2)
        TransactionTemplate(tx).executeWithoutResult {
            val school = schools.saveAndFlush(School(name = "Fixture school ${UUID.randomUUID().toString().take(8)}"))
            val crew = crews.findById(s.crew).orElseThrow(); crew.affiliatedSchool = school; crew.verifiedSchoolAutoJoinEnabled = true
            val applicant = accounts.findById(user).orElseThrow(); applicant.userType = AccountType.KUSBF; applicant.markUniversityVerified()
            profiles.saveAndFlush(AccountProfile(account = applicant, displayName = "Synthetic", school = school, studentNumber = "20260001", gender = ProfileGender.FEMALE))
        }
        accept(user, invitation.token).andExpect(status().isOk)
        crewService.approveAfterSchoolVerification(SchoolEmailVerified(user))
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM crew_memberships WHERE account_id=?", Int::class.java, user)).isZero()
        mvc.perform(post("/api/crews/${s.crew}/applications").header("Authorization", "Bearer ${jwt.generateAccessToken(user)}")
            .contentType(MediaType.APPLICATION_JSON).content("{\"crewPIN\":\"1234\"}")).andExpect(status().isBadRequest)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM crew_memberships WHERE account_id=?", Int::class.java, user)).isZero()
        val application = jdbc.queryForObject("SELECT id FROM membership_applications WHERE account_id=? AND crew_id=?", Long::class.java, user, s.crew)!!
        crewService.processApplication(s.captain, s.crew, application, true)
        mvc.perform(get("/api/crews/${s.crew}/members").header("Authorization", "Bearer ${jwt.generateAccessToken(user)}"))
            .andExpect(status().isOk)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM crew_memberships WHERE account_id=? AND role='CREW_MEMBER'", Int::class.java, user)).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_account_targets WHERE account_id=?", Int::class.java, user)).isEqualTo(1)
    }

    private fun concurrent(actions: List<() -> Int>): List<Int> {
        val start = CountDownLatch(1); val pool = Executors.newFixedThreadPool(actions.size)
        try {
            val calls = actions.map { action -> pool.submit(Callable { start.await(5, TimeUnit.SECONDS); action() }) }
            start.countDown(); return calls.map { it.get(30, TimeUnit.SECONDS) }
        } finally { pool.shutdownNow() }
    }
    @Test fun `last-use race cannot exceed the limit across different applicants`() {
        val s = setup(); val invitation = service.create(s.captain, s.crew, 24, 1); val first = account(); val second = account()
        assertThat(concurrent(listOf({ accept(first, invitation.token).andReturn().response.status }, { accept(second, invitation.token).andReturn().response.status }))).containsExactlyInAnyOrder(200, 404)
        assertThat(count(s)).isEqualTo(1)
    }
    @Test fun `an invitation stops working when its issuer loses manager access`() {
        val s = setup(); val invitation = service.create(s.captain, s.crew, 24, 1)
        jdbc.update("UPDATE crew_memberships SET status='LEFT' WHERE account_id=?", s.captain)
        preview(invitation.token).andExpect(status().isNotFound)
        accept(account(), invitation.token).andExpect(status().isNotFound)
    }
    @Test fun `manager create defaults are valid while invalid limits and pending crews are rejected`() {
        val s = setup()
        mvc.perform(post("/api/crews/${s.crew}/invitations").header("Authorization", "Bearer ${jwt.generateAccessToken(s.captain)}")
            .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isOk).andExpect(jsonPath("$.data.invitation.maxUses").value(50))
        mvc.perform(post("/api/crews/${s.crew}/invitations").header("Authorization", "Bearer ${jwt.generateAccessToken(s.captain)}")
            .contentType(MediaType.APPLICATION_JSON).content("{\"maxUses\":501}")).andExpect(status().isBadRequest)
        jdbc.update("UPDATE crews SET approval_status='PENDING',status='INACTIVE' WHERE id=?", s.crew)
        mvc.perform(post("/api/crews/${s.crew}/invitations").header("Authorization", "Bearer ${jwt.generateAccessToken(s.captain)}")
            .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden)
    }
    @Test fun `concurrent retries by the same applicant are idempotent`() {
        val s = setup(); val invitation = service.create(s.captain, s.crew, 24, 1); val user = account()
        assertThat(concurrent(List(2) { { accept(user, invitation.token).andReturn().response.status } })).containsExactly(200, 200)
        assertThat(count(s)).isEqualTo(1)
    }
    @Test fun `verified phone recovery is authenticated account-scoped and uncached`() {
        val user = account(AccountStatus.PENDING_PROFILE)
        TransactionTemplate(tx).executeWithoutResult { phones.saveAndFlush(VerifiedPhoneIdentity(account = accounts.getReferenceById(user), normalizedPhoneNumber = "+821000000000", verifiedAt = LocalDateTime.now())) }
        mvc.perform(get("/api/accounts/onboarding")).andExpect(status().isUnauthorized)
        mvc.perform(get("/api/accounts/onboarding").header("Authorization", "Bearer ${jwt.generateAccessToken(user)}"))
            .andExpect(status().isOk).andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.data.verifiedPhoneNumber").value("+821000000000"))
        mvc.perform(get("/api/accounts/onboarding").header("Authorization", "Bearer ${jwt.generateAccessToken(account())}"))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.verifiedPhoneNumber").isEmpty)
    }
}
