package com.boardbuddy.boardbuddyserver.developer

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import com.boardbuddy.boardbuddyserver.developer.infrastructure.*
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
import tools.jackson.databind.ObjectMapper
import java.time.LocalDateTime
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
class DeveloperOperationsIntegrationTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var mapper: ObjectMapper
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var schools: com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
    @Autowired lateinit var profiles: com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
    @Autowired lateinit var access: com.boardbuddy.boardbuddyserver.developer.application.DeveloperAccessService
    @Autowired lateinit var transactionManager: org.springframework.transaction.PlatformTransactionManager
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var members: CrewMembershipRepository
    @Autowired lateinit var applications: MembershipApplicationRepository
    @Autowired lateinit var grants: DeveloperAgentGrantRepository
    @Autowired lateinit var audits: DeveloperOperationAuditRepository
    @Autowired lateinit var operations: com.boardbuddy.boardbuddyserver.developer.application.DeveloperOperationsService
    @Autowired lateinit var invitationRepository: CrewInvitationRepository
    @Autowired lateinit var jdbc: org.springframework.jdbc.core.JdbcTemplate
    @MockitoBean lateinit var developers: SchoolManagementDeveloperAccess
    private val base = "/api/developer/operations"

    @Test
    fun onlyActiveAllowlistedDeveloperCanReadAndIssueCredentials() {
        val developer = developer()
        val admin = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = true))
        val pending = accounts.saveAndFlush(Account(status = AccountStatus.PENDING_PROFILE))
        whenever(developers.isDeveloper(pending.id)).thenReturn(true)
        mvc.perform(get("$base/users")).andExpect(status().isUnauthorized)
        mvc.perform(get("$base/users").header("Authorization", bearer(admin))).andExpect(status().isForbidden)
        mvc.perform(get("$base/users").header("Authorization", bearer(pending))).andExpect(status().isForbidden)
        mvc.perform(post("/api/developer/agent-grants").header("Authorization", bearer(admin))
            .contentType("application/json").content(grantBody())).andExpect(status().isForbidden)
        mvc.perform(get("$base/users").header("Authorization", bearer(developer)))
            .andExpect(status().isOk).andExpect(header().string("Cache-Control", "no-store"))
    }

    @Test
    fun scopedAgentReadsButCannotWriteIssueGrantsOrUseAnyLegacySessionRoute() {
        val developer = developer()
        val grant = issue(developer)
        val token = grant.second
        val crew = crew()
        mvc.perform(get("$base/crews/${crew.id}").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.crewCode").value(crew.publicCode))
        mvc.perform(get("$base/users").header("Authorization", "Bearer $token")).andExpect(status().isForbidden)
        mvc.perform(patch("$base/crews/${crew.id}").header("Authorization", "Bearer $token")
            .contentType("application/json").content(crewUpdate(crew))).andExpect(status().isForbidden)
        for (path in listOf("/api/admin/users", "/api/users/me", "/api/auth/providers", "/api/developer/agent-grants", "/api/test/signup-audit")) {
            mvc.perform(get(path).header("Authorization", "Bearer $token")).andExpect(status().isUnauthorized)
        }
        mvc.perform(post("/api/developer/agent-grants").header("Authorization", "Bearer $token")
            .contentType("application/json").content(grantBody())).andExpect(status().isUnauthorized)
        assertThat(grants.findById(grant.first).orElseThrow().tokenHash).doesNotContain(token)
        assertThat(audits.findAll().filter { it.agentGrantId == grant.first }).anyMatch { it.operation == "CREW_READ" }
        mvc.perform(get("/api/developer/agent-grants").header("Authorization", bearer(developer)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data[0].token").doesNotExist())
    }

    @Test
    fun revokedExpiredAndRemovedDeveloperGrantsImmediatelyLoseAccess() {
        val developer = developer()
        val revoked = issue(developer)
        mvc.perform(post("/api/developer/agent-grants/${revoked.first}/revoke").header("Authorization", bearer(developer))
            .contentType("application/json").content("""{"reason":"Task completed"}""")).andExpect(status().isOk)
        denied(revoked.second)
        val expired = issue(developer)
        grants.findById(expired.first).orElseThrow().also { it.expiresAt = LocalDateTime.now().minusDays(1); grants.saveAndFlush(it) }
        denied(expired.second)
        val removed = issue(developer)
        whenever(developers.isDeveloper(developer.id)).thenReturn(false)
        denied(removed.second)
        whenever(developers.isDeveloper(developer.id)).thenReturn(true)
        accounts.findById(developer.id!!).orElseThrow().also { it.status = AccountStatus.SUSPENDED; accounts.saveAndFlush(it) }
        denied(removed.second)
        mvc.perform(get("$base/crews").header("Authorization", "Bearer bbops_${"a".repeat(43)}")).andExpect(status().isUnauthorized)
    }

    @Test
    fun anotherDeveloperCannotRevokeOrListTheOwnersCredential() {
        val owner = developer()
        val other = developer()
        val grant = issue(owner)
        mvc.perform(get("/api/developer/agent-grants").header("Authorization", bearer(other)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data").isEmpty)
        mvc.perform(post("/api/developer/agent-grants/${grant.first}/revoke").header("Authorization", bearer(other))
            .contentType("application/json").content("""{"reason":"Other task"}""")).andExpect(status().isNotFound)
    }

    @Test
    fun agentWritesAreAuditedAndWrongTargetOrReasonRollBackAllChanges() {
        val developer = developer()
        val grant = issue(developer, listOf("CREW_WRITE", "AUDIT_READ"))
        val crew = crew()
        mvc.perform(patch("$base/crews/${crew.id}").header("Authorization", "Bearer ${grant.second}")
            .contentType("application/json").content(crewUpdate(crew)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.inviteLinkAutoJoinEnabled").value(true))
        assertThat(crews.findById(crew.id!!).orElseThrow().inviteLinkAutoJoinEnabled).isTrue()
        val audit = audits.findAll().single { it.resourceId == crew.id.toString() && it.operation == "CREW_UPDATE" }
        assertThat(audit.developerAccountId).isEqualTo(developer.id)
        assertThat(audit.agentGrantId).isEqualTo(grant.first)
        assertThat(audit.beforeState).contains("\"inviteLinkAutoJoinEnabled\":false")
        assertThat(audit.afterState).contains("\"inviteLinkAutoJoinEnabled\":true")
        val count = audits.count()
        mvc.perform(patch("$base/crews/${crew.id}").header("Authorization", "Bearer ${grant.second}")
            .contentType("application/json").content(crewUpdate(crew).replace(crew.publicCode!!, "CR-WRONG")))
            .andExpect(status().isBadRequest)
        mvc.perform(patch("$base/crews/${crew.id}").header("Authorization", "Bearer ${grant.second}")
            .contentType("application/json").content(crewUpdate(crew).replace("Enable approved auto join", "  ")))
            .andExpect(status().isBadRequest)
        assertThat(audits.count()).isEqualTo(count)
        mvc.perform(get("$base/audits").header("Authorization", "Bearer ${grant.second}"))
            .andExpect(status().isOk).andExpect(jsonPath("$.data[0].tokenHash").doesNotExist())
    }

    @Test
    fun developerCreatesCrewForRequestedCaptainAndTransfersRoleThroughExistingRules() {
        val developer = developer()
        val captain = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val response = mvc.perform(post("$base/crews").header("Authorization", bearer(developer))
            .contentType("application/json").content(mapper.writeValueAsString(mapOf("requesterAccountId" to captain.id,
                "expectedUserCode" to captain.publicCode, "name" to "Operations-${UUID.randomUUID()}", "reason" to "Requested crew creation"))))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        val crewId = mapper.readTree(response).path("data").path("id").asLong()
        assertThat(members.findAllByCrewIdAndStatus(crewId, CrewMembershipStatus.ACTIVE).single().role).isEqualTo(CrewRole.CREW_CAPTAIN)
        mvc.perform(patch("$base/users/${captain.id}/crews/$crewId/role").header("Authorization", bearer(developer))
            .contentType("application/json").content(mapper.writeValueAsString(mapOf("expectedUserCode" to captain.publicCode,
                "role" to "CREW_MEMBER", "reason" to "Unsafe captain demotion")))).andExpect(status().isBadRequest)
        mvc.perform(get("$base/crews/$crewId/members").header("Authorization", bearer(developer)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data[0].userCode").value(captain.publicCode))
    }

    @Test
    fun developerInvitationAcceptsFourteenDaysAndRejectsLongerDurations() {
        val developer = developer()
        val crew = crew()
        val manager = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        members.saveAndFlush(CrewMembership(account = manager, crew = crew, role = CrewRole.CREW_CAPTAIN,
            status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()).apply { updateManagerAccess(true) })
        fun issue(hours: Int?) = mvc.perform(post("$base/crews/${crew.id}/invitations").header("Authorization", bearer(developer))
            .contentType("application/json").content(mapper.writeValueAsString(buildMap<String, Any> {
                this["expectedCrewCode"] = crew.publicCode!!; this["managerAccountId"] = manager.id!!
                this["reason"] = "Verify supported invitation duration"
                if (hours != null) this["hours"] = hours
            })))
        for (hours in listOf(336, null)) {
            val data = mapper.readTree(issue(hours).andExpect(status().isCreated).andReturn().response.contentAsString).path("data")
            val saved = invitationRepository.findById(data.path("invitation").path("id").asString()).orElseThrow()
            assertThat(saved.expiresAt).isEqualTo(saved.createdAt.plusHours((hours ?: 72).toLong()))
        }
        issue(337).andExpect(status().isBadRequest)
    }

    @Test
    fun invitationUsesExplicitActiveManagerAndNeverPersistsRawTokenInAudit() {
        val developer = developer()
        val crew = crew()
        val manager = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        members.saveAndFlush(CrewMembership(account = manager, crew = crew, role = CrewRole.CREW_CAPTAIN,
            status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()).apply { updateManagerAccess(true) })
        val body = mapper.writeValueAsString(mapOf("expectedCrewCode" to crew.publicCode, "managerAccountId" to manager.id,
            "hours" to 72, "maxUses" to 10, "reason" to "Requested crew invitations"))
        val response = mvc.perform(post("$base/crews/${crew.id}/invitations").header("Authorization", bearer(developer))
            .contentType("application/json").content(body)).andExpect(status().isCreated)
            .andExpect(header().string("Cache-Control", "no-store")).andReturn().response.contentAsString
        val data = mapper.readTree(response).path("data")
        val token = data.path("token").asString()
        val invitationId = data.path("invitation").path("id").asString()
        assertThat(invitationRepository.findById(invitationId).orElseThrow().maxUses).isEqualTo(10)
        mvc.perform(post("/api/public/crew-invitations/preview").contentType("application/json")
            .content(mapper.writeValueAsString(mapOf("token" to token)))).andExpect(status().isOk)
        val audit = audits.findAll().single { it.operation == "INVITATION_CREATE" && it.resourceId == crew.id.toString() }
        assertThat(audit.afterState).doesNotContain(token, "tokenHash")
        mvc.perform(post("$base/crews/${crew.id}/invitations").header("Authorization", bearer(developer))
            .contentType("application/json").content(mapper.writeValueAsString(mapOf("expectedCrewCode" to crew.publicCode,
                "managerAccountId" to developer.id, "hours" to 72, "maxUses" to 10, "reason" to "Reject unrelated manager"))))
            .andExpect(status().isForbidden)
        mvc.perform(post("$base/crews/${crew.id}/invitations/$invitationId/revoke").header("Authorization", bearer(developer))
            .contentType("application/json").content(mapper.writeValueAsString(mapOf("expectedCrewCode" to crew.publicCode, "reason" to "Revoke requested link"))))
            .andExpect(status().isOk)
        mvc.perform(post("/api/public/crew-invitations/preview").contentType("application/json")
            .content(mapper.writeValueAsString(mapOf("token" to token)))).andExpect(status().isNotFound)
    }

    @Test
    fun agentCanApproveApplicationButDuplicateApprovalKeepsOneActiveMembership() {
        val developer = developer()
        val grant = issue(developer, listOf("USER_WRITE"))
        val user = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val pending = applications.saveAndFlush(MembershipApplication(account = user, crew = crew(), status = MembershipApplicationStatus.PENDING))
        val url = "$base/users/${user.id}/crew-applications/${pending.id}/approve"
        val body = mapper.writeValueAsString(mapOf("expectedUserCode" to user.publicCode, "reason" to "Approve confirmed member"))
        mvc.perform(patch(url).header("Authorization", "Bearer ${grant.second}").contentType("application/json").content(body)).andExpect(status().isOk)
        mvc.perform(patch(url).header("Authorization", "Bearer ${grant.second}").contentType("application/json").content(body)).andExpect(status().isBadRequest)
        assertThat(members.findAllByAccountIdAndStatus(user.id!!, CrewMembershipStatus.ACTIVE)).hasSize(1)
    }

    @Test
    fun pendingCrewReviewAffiliationAndStudentConversionKeepDomainChecksAndSafeAudits() {
        val developer = developer()
        val user = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        profiles.saveAndFlush(AccountProfile(account = user, displayName = "Before Name", gender = ProfileGender.MALE))
        val school = schools.saveAndFlush(School(name = "Operations University-${UUID.randomUUID()}"))
        val pending = crews.saveAndFlush(CoreCrew(name = "Pending-${UUID.randomUUID()}", status = CrewStatus.INACTIVE,
            approvalStatus = CrewApprovalStatus.PENDING, requestedBy = user, crewPin = "0123", crewPinHash = "unused"))
        mvc.perform(post("$base/crews/${pending.id}/approval").header("Authorization", bearer(developer))
            .contentType("application/json").content(mapper.writeValueAsString(mapOf("expectedCrewCode" to pending.publicCode,
                "decision" to "APPROVE", "reason" to "Review requested crew"))))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.approvalStatus").value("APPROVED"))
        mvc.perform(put("$base/crews/${pending.id}/school-affiliation").header("Authorization", bearer(developer))
            .contentType("application/json").content(mapper.writeValueAsString(mapOf("expectedCrewCode" to pending.publicCode,
                "schoolId" to school.id, "reason" to "Confirm requested affiliation"))))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.schoolId").value(school.id))
        mvc.perform(patch("$base/users/${user.id}/student-profile").header("Authorization", bearer(developer))
            .contentType("application/json").content(mapper.writeValueAsString(mapOf("expectedUserCode" to user.publicCode,
                "displayName" to "Private Student Name", "schoolId" to school.id, "studentNumber" to "PRIVATE-2026",
                "reason" to "Confirm requested student conversion"))))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.userType").value("KUSBF"))
            .andExpect(jsonPath("$.data.universityVerificationStatus").value("NOT_VERIFIED"))
        mvc.perform(patch("$base/users/${user.id}/platform-admin").header("Authorization", bearer(developer))
            .contentType("application/json").content(mapper.writeValueAsString(mapOf("expectedUserCode" to user.publicCode,
                "platformAdmin" to true, "reason" to "Grant approved platform access"))))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.platformAdmin").value(true))
        for (audit in audits.findAll().filter { it.resourceType == "USER" && it.resourceId == user.id.toString() }) {
            assertThat(audit.beforeState.orEmpty() + audit.afterState.orEmpty()).doesNotContain("Private Student Name", "PRIVATE-2026")
        }
        // Platform admin does not confer developer access.
        mvc.perform(get("$base/crews").header("Authorization", bearer(user))).andExpect(status().isForbidden)
    }

    @Test
    fun captainTransferAuditNamesBothAccountsAndTheirRoleChanges() {
        val developer = developer()
        val crew = crew()
        val oldCaptain = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val newCaptain = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        members.saveAndFlush(CrewMembership(account = oldCaptain, crew = crew, role = CrewRole.CREW_CAPTAIN,
            status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()).apply { updateManagerAccess(true) })
        members.saveAndFlush(CrewMembership(account = newCaptain, crew = crew, role = CrewRole.CREW_MANAGER,
            status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()).apply { updateManagerAccess(true) })
        mvc.perform(patch("$base/users/${newCaptain.id}/crews/${crew.id}/role").header("Authorization", bearer(developer))
            .contentType("application/json").content(mapper.writeValueAsString(mapOf("expectedUserCode" to newCaptain.publicCode,
                "role" to "CREW_CAPTAIN", "reason" to "Requested captain transfer")))).andExpect(status().isOk)
        val audit = audits.findAll().single { it.operation == "USER_ROLE" && it.resourceId == newCaptain.id.toString() }
        val before = mapper.readTree(audit.beforeState).path("demotedCaptains")
        val after = mapper.readTree(audit.afterState).path("demotedCaptains")
        assertThat(before.single().path("accountId").asLong()).isEqualTo(oldCaptain.id)
        assertThat(before.single().path("role").asString()).isEqualTo("CREW_CAPTAIN")
        assertThat(after.single().path("accountId").asLong()).isEqualTo(oldCaptain.id)
        assertThat(after.single().path("role").asString()).isEqualTo("CREW_MANAGER")
        assertThat(audit.afterState).contains("CREW_CAPTAIN")
    }

    @Test
    fun activeAgentGrantsStayListedBehindMoreThanOneHundredNewerRecords() {
        val developer = developer()
        val active = issue(developer)
        val now = LocalDateTime.now()
        repeat(101) { index ->
            grants.save(com.boardbuddy.boardbuddyserver.developer.domain.DeveloperAgentGrant(developerAccountId = developer.id!!,
                agentName = "Old $index", tokenHash = UUID.randomUUID().toString().replace("-", "").repeat(2),
                scopes = "CREW_READ", expiresAt = now.minusDays(1), createdAt = now.plusMinutes(index + 1L), revokedAt = now))
        }
        val listed = mvc.perform(get("/api/developer/agent-grants").header("Authorization", bearer(developer)))
            .andExpect(status().isOk).andReturn().response.contentAsString
        assertThat(listed).contains(active.first)
        mvc.perform(post("/api/developer/agent-grants/${active.first}/revoke").header("Authorization", bearer(developer))
            .contentType("application/json").content("""{"reason":"Found in the list"}""")).andExpect(status().isOk)
    }

    @Test
    fun concurrentApproveAndRejectDecideOnTheLockedCrewAndNeverOverwriteTheFinishedDecision() {
        val developer = developer()
        val requester = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val pending = crews.saveAndFlush(CoreCrew(name = "Race-${UUID.randomUUID()}", status = CrewStatus.INACTIVE,
            approvalStatus = CrewApprovalStatus.PENDING, requestedBy = requester, crewPin = "0123", crewPinHash = "unused"))
        val auth = org.springframework.security.authentication.UsernamePasswordAuthenticationToken(developer.id!!, null, emptyList())
        val approved = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        java.util.concurrent.Executors.newFixedThreadPool(2).use { executor ->
            val approve = executor.submit(java.util.concurrent.Callable {
                org.springframework.transaction.support.TransactionTemplate(transactionManager).execute {
                    operations.reviewCrew(auth, pending.id!!, pending.publicCode!!,
                        com.boardbuddy.boardbuddyserver.crew.application.CrewAdminService.CrewApprovalDecision.APPROVE, "Approve requested crew")
                    approved.countDown()
                    check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                }
            })
            check(approved.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val reject = executor.submit(java.util.concurrent.Callable {
                operations.reviewCrew(auth, pending.id!!, pending.publicCode!!,
                    com.boardbuddy.boardbuddyserver.crew.application.CrewAdminService.CrewApprovalDecision.REJECT, "Reject requested crew")
            })
            try {
                org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.TimeoutException::class.java) {
                    reject.get(300, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
            } finally { release.countDown() }
            approve.get(5, java.util.concurrent.TimeUnit.SECONDS)
            assertThat(runCatching { reject.get(5, java.util.concurrent.TimeUnit.SECONDS) }.exceptionOrNull()).isNotNull()
        }
        val saved = crews.findById(pending.id!!).orElseThrow()
        assertThat(saved.approvalStatus).isEqualTo(CrewApprovalStatus.APPROVED)
        assertThat(saved.status).isEqualTo(CrewStatus.ACTIVE)
        assertThat(members.findAllByCrewIdAndStatus(pending.id!!, CrewMembershipStatus.ACTIVE).single().role).isEqualTo(CrewRole.CREW_CAPTAIN)
    }

    @Test
    fun revocationWaitsForInflightGrantOperationThenPreventsFurtherUse() {
        val developer = developer()
        val grant = issue(developer)
        val principal = com.boardbuddy.boardbuddyserver.developer.application.DeveloperAgentPrincipal(developer.id!!, grant.first)
        val agentAuth = org.springframework.security.authentication.UsernamePasswordAuthenticationToken(principal, null, emptyList())
        val humanAuth = org.springframework.security.authentication.UsernamePasswordAuthenticationToken(developer.id!!, null, emptyList())
        val locked = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val revokeStarted = java.util.concurrent.CountDownLatch(1)
        java.util.concurrent.Executors.newFixedThreadPool(2).use { executor ->
            val operation = executor.submit(java.util.concurrent.Callable {
                org.springframework.transaction.support.TransactionTemplate(transactionManager).execute {
                    operations.searchCrews(agentAuth, "", 0, 1)
                    locked.countDown()
                    check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                }
            })
            check(locked.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val revoke = executor.submit(java.util.concurrent.Callable {
                revokeStarted.countDown()
                access.revoke(humanAuth, grant.first, "Revoke after in-flight operation")
            })
            try {
                check(revokeStarted.await(5, java.util.concurrent.TimeUnit.SECONDS))
                org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.TimeoutException::class.java) {
                    revoke.get(200, java.util.concurrent.TimeUnit.MILLISECONDS)
                }
            } finally { release.countDown() }
            operation.get(5, java.util.concurrent.TimeUnit.SECONDS)
            assertThat(revoke.get(5, java.util.concurrent.TimeUnit.SECONDS).revokedAt).isNotNull()
        }
        denied(grant.second)
    }

    @Test
    fun auditValidationFailureRollsBackTheDomainWriteInTheSameTransaction() {
        val developer = developer()
        val crew = crew()
        val count = audits.count()
        val auth = org.springframework.security.authentication.UsernamePasswordAuthenticationToken(developer.id!!, null, emptyList())
        val result = runCatching { operations.updateCrew(auth, crew.id!!, crew.publicCode!!, "Should roll back", true, null, null, " ") }
        assertThat(result.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
        val saved = crews.findById(crew.id!!).orElseThrow()
        assertThat(saved.name).isEqualTo(crew.name)
        assertThat(saved.inviteLinkAutoJoinEnabled).isFalse()
        assertThat(audits.count()).isEqualTo(count)
    }

    @Test
    fun invalidGrantLimitsAndPaginationAreRejected() {
        val developer = developer()
        mvc.perform(post("/api/developer/agent-grants").header("Authorization", bearer(developer)).contentType("application/json")
            .content(grantBody().replace("60", "1441"))).andExpect(status().isBadRequest)
        mvc.perform(get("$base/crews").param("limit", "101").header("Authorization", bearer(developer))).andExpect(status().isBadRequest)
        mvc.perform(get("$base/users").param("limit", "0").header("Authorization", bearer(developer))).andExpect(status().isBadRequest)
        mvc.perform(patch("$base/users/${developer.id}/platform-admin").header("Authorization", bearer(developer))
            .contentType("application/json").content(mapper.writeValueAsString(mapOf("expectedUserCode" to developer.publicCode, "reason" to "Missing required boolean"))))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun onlyAMonitorOnlyGrantMayOutliveOneDay() {
        val developer = developer()
        fun request(minutes: Int, vararg scopes: String) = mvc.perform(post("/api/developer/agent-grants")
            .header("Authorization", bearer(developer)).contentType("application/json")
            .content(grantBody(scopes.toList(), minutes)))
        request(129_600, "MONITOR_READ").andExpect(status().isCreated)
        request(129_601, "MONITOR_READ").andExpect(status().isBadRequest)
        request(1_441, "MONITOR_READ", "CREW_READ").andExpect(status().isBadRequest)
        request(1_441, "AUDIT_READ").andExpect(status().isBadRequest)
        request(1_440, "MONITOR_READ", "CREW_READ").andExpect(status().isCreated)
    }

    @Test
    fun dailySummaryRequiresItsOwnScopeAndGrantsNothingElse() {
        val developer = developer()
        val admin = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = true))
        val monitor = issue(developer, listOf("MONITOR_READ"))
        val other = issue(developer, listOf("CREW_READ", "USER_READ", "AUDIT_READ"))
        val path = "$base/daily-summary"
        mvc.perform(get(path)).andExpect(status().isUnauthorized)
        mvc.perform(get(path).header("Authorization", bearer(admin))).andExpect(status().isForbidden)
        mvc.perform(get(path).header("Authorization", "Bearer ${other.second}")).andExpect(status().isForbidden)
        for (route in listOf("users", "crews", "audits")) {
            mvc.perform(get("$base/$route").header("Authorization", "Bearer ${monitor.second}")).andExpect(status().isForbidden)
        }
        mvc.perform(get(path).param("hours", "169").header("Authorization", "Bearer ${monitor.second}")).andExpect(status().isBadRequest)
        mvc.perform(get(path).header("Authorization", bearer(developer))).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.grantExpiresAt").isEmpty)
        mvc.perform(get(path).header("Authorization", "Bearer ${monitor.second}")).andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.data.grantExpiresAt").isNotEmpty)
        assertThat(audits.findAll().filter { it.agentGrantId == monitor.first }.map { it.operation }).containsExactly("DAILY_SUMMARY_READ")
    }

    @Test
    fun dailySummaryAggregatesUpcomingStateWithoutPersonalData() {
        val developer = developer()
        val crew = crew()
        val now = LocalDateTime.now(java.time.ZoneId.of("Asia/Seoul"))
        val today = now.toLocalDate()
        val secretName = "Private-${UUID.randomUUID()}"
        val people = (1..4).map { accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE)) }
        people.forEach { profiles.saveAndFlush(AccountProfile(account = it, displayName = secretName, gender = ProfileGender.MALE)) }
        val house = house("Over", 1, now.minusDays(3))
        val quiet = house("Unlimited", 1, now.minusHours(1), capacityLimited = false)
        // One regular booking plus one approved over the limit: over capacity, but explained.
        val tomorrow = day(house, today.plusDays(1))
        reserve(tomorrow, crew, people[0], "CONFIRMED", now.minusHours(2))
        reserve(tomorrow, crew, people[1], "CONFIRMED", now.minusDays(2), overridden = true)
        reserve(tomorrow, crew, people[2], "WAITING", now.minusHours(2), waitlistReason = "HOUSE_FULL")
        reserve(tomorrow, crew, people[3], "CANCELED", now.minusDays(2), canceledAt = now.minusHours(1))
        // Two regular bookings for one seat: nothing explains this one.
        val later = day(house, today.plusDays(2))
        reserve(later, crew, people[0], "CONFIRMED", now.minusDays(2))
        reserve(later, crew, people[1], "CONFIRMED", now.minusDays(2))
        reserve(day(house, today.minusDays(1)), crew, people[0], "CONFIRMED", now.minusDays(2))
        val unlimited = day(quiet, today)
        reserve(unlimited, crew, people[0], "CONFIRMED", now.minusDays(2))
        reserve(unlimited, crew, people[1], "CONFIRMED", now.minusDays(2))
        members.saveAndFlush(CrewMembership(account = people[0], crew = crew, role = CrewRole.CREW_MEMBER,
            status = CrewMembershipStatus.ACTIVE, joinedAt = now.minusHours(1)))
        applications.saveAndFlush(MembershipApplication(account = people[1], crew = crew, status = MembershipApplicationStatus.PENDING))
        jdbc.update("INSERT INTO manager_action_logs (public_code, manager_account_id, target_account_id, season_house_id, action_type, reason, created_at) VALUES (?,?,?,?,?,?,?)",
            code("AL"), people[0].id, people[1].id, house, "RESERVATION_APPROVED", secretName, now.minusHours(1))
        mvc.perform(patch("$base/crews/${crew.id}").header("Authorization", bearer(developer))
            .contentType("application/json").content(crewUpdate(crew))).andExpect(status().isOk)

        val body = mvc.perform(get("$base/daily-summary").header("Authorization", "Bearer ${issue(developer, listOf("MONITOR_READ")).second}"))
            .andExpect(status().isOk).andReturn().response.contentAsString
        assertThat(body).doesNotContain(secretName)
        people.forEach { assertThat(body).doesNotContain(it.publicCode) }
        val data = mapper.readTree(body).path("data")

        val over = data.path("seasonHouses").single { it.path("id").asLong() == house }
        assertThat(over.path("changedInWindow").asBoolean()).isFalse()
        assertThat(over.path("days").toList().map { it.path("date").asString() }).containsExactly(today.plusDays(1).toString(), today.plusDays(2).toString())
        val explained = over.path("days")[0]
        assertThat(listOf("confirmed", "overridden", "waiting", "waitingHouseFull").map { explained.path(it).asInt() }).containsExactly(2, 1, 1, 1)
        assertThat(explained.path("overCapacity").asBoolean()).isTrue()
        assertThat(explained.path("unexplainedOverCapacity").asBoolean()).isFalse()
        assertThat(over.path("days")[1].path("unexplainedOverCapacity").asBoolean()).isTrue()
        val booking = over.path("crews").single()
        assertThat(listOf("nights", "people", "newNights").map { booking.path(it).asInt() }).containsExactly(4, 2, 1)

        val open = data.path("seasonHouses").single { it.path("id").asLong() == quiet }
        assertThat(open.path("changedInWindow").asBoolean()).isTrue()
        assertThat(open.path("days")[0].path("overCapacity").asBoolean()).isFalse()

        val crewStatus = data.path("crews").single { it.path("crewId").asLong() == crew.id }
        assertThat(listOf("members", "newMembers", "pendingApplications").map { crewStatus.path(it).asInt() }).containsExactly(1, 1, 1)
        assertThat(crewStatus.path("oldestPendingAt").isNull).isFalse()
        assertThat(data.path("reservations").path("created").asInt()).isEqualTo(2)
        assertThat(data.path("reservations").path("canceled").asInt()).isEqualTo(1)
        // The audited read of an earlier summary is not a change; the crew update is.
        assertThat(data.path("developerChanges").toList().filter { it.path("developerAccountId").asLong() == developer.id }
            .map { it.path("operation").asString() }).containsExactlyInAnyOrder("CREW_UPDATE", "AGENT_GRANT_ISSUE")
        assertThat(data.path("managerActions").single { it.path("seasonHouseId").asLong() == house }.path("count").asInt()).isEqualTo(1)
    }

    private fun code(prefix: String) = "$prefix-${UUID.randomUUID().toString().replace("-", "").take(8).uppercase()}"
    private fun house(name: String, capacity: Int, updatedAt: LocalDateTime, capacityLimited: Boolean = true): Long {
        val code = code("SH")
        jdbc.update("INSERT INTO season_houses (public_code, name, daily_capacity, capacity_limited, updated_at) VALUES (?,?,?,?,?)",
            code, name, capacity, capacityLimited, updatedAt)
        return jdbc.queryForObject("SELECT id FROM season_houses WHERE public_code = ?", Long::class.java, code)!!
    }
    private fun day(house: Long, date: java.time.LocalDate): Long {
        jdbc.update("INSERT INTO reservation_days (season_house_id, reservation_date) VALUES (?,?)", house, date)
        return jdbc.queryForObject("SELECT id FROM reservation_days WHERE season_house_id = ? AND reservation_date = ?", Long::class.java, house, date)!!
    }
    private fun reserve(day: Long, crew: CoreCrew, account: Account, status: String, createdAt: LocalDateTime,
        overridden: Boolean = false, waitlistReason: String? = null, canceledAt: LocalDateTime? = null) {
        jdbc.update("""INSERT INTO reservations (public_code, reservation_day_id, booking_crew_id, participant_account_id,
            requested_by_account_id, status, quota_overridden, waitlist_reason, created_at, canceled_at) VALUES (?,?,?,?,?,?,?,?,?,?)""",
            code("RS"), day, crew.id, account.id, account.id, status, overridden, waitlistReason, createdAt, canceledAt)
    }
    private fun denied(token: String) { mvc.perform(get("$base/crews").header("Authorization", "Bearer $token")).andExpect(status().isUnauthorized) }
    private fun developer() = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE)).also { whenever(developers.isDeveloper(it.id)).thenReturn(true) }
    private fun crew() = crews.saveAndFlush(CoreCrew(name = "Ops-${UUID.randomUUID()}", status = CrewStatus.ACTIVE,
        crewPin = "0123", crewPinHash = "unused"))
    private fun bearer(account: Account) = "Bearer ${jwt.generateAccessToken(account.id)}"
    private fun grantBody(scopes: List<String> = listOf("CREW_READ"), minutes: Int = 60) = mapper.writeValueAsString(mapOf("agentName" to "Integration Agent",
        "scopes" to scopes, "expiresInMinutes" to minutes, "reason" to "Dispatch verified task"))
    private fun issue(developer: Account, scopes: List<String> = listOf("CREW_READ")): Pair<String, String> {
        val response = mvc.perform(post("/api/developer/agent-grants").header("Authorization", bearer(developer))
            .contentType("application/json").content(grantBody(scopes))).andExpect(status().isCreated).andReturn().response.contentAsString
        val data = mapper.readTree(response).path("data")
        return data.path("grant").path("id").asString() to data.path("token").asString()
    }
    private fun crewUpdate(crew: CoreCrew) = mapper.writeValueAsString(mapOf("expectedCrewCode" to crew.publicCode,
        "inviteLinkAutoJoinEnabled" to true, "reason" to "Enable approved auto join"))

    companion object {
        private val mysql = IntegrationMySql("developer_operations")
        @JvmStatic @DynamicPropertySource fun properties(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
}
