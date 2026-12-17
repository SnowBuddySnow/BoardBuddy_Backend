package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SocialIdentityRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplication
import com.boardbuddy.boardbuddyserver.crew.domain.MembershipApplicationStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.MembershipApplicationRepository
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
class SignupAuditCleanupIntegrationTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var mapper: ObjectMapper
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var socialIdentities: SocialIdentityRepository
    @Autowired lateinit var verifiedPhones: VerifiedPhoneIdentityRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var applications: MembershipApplicationRepository
    @MockitoBean lateinit var developers: SchoolManagementDeveloperAccess

    @Test
    fun unusedAuditAccountIsDeletedOutright() {
        val developer = developer()
        val auditId = createAudit(developer)

        mvc.perform(delete("/api/admin/signup-audits/$auditId").header("Authorization", bearer(developer)))
            .andExpect(status().isOk)

        assertThat(accounts.findById(auditId)).isEmpty
    }

    @Test
    fun auditAccountWithActivityHistoryIsWithdrawnInsteadOfFailing() {
        val developer = developer()
        val auditId = createAudit(developer)
        val crew = crews.saveAndFlush(
            CoreCrew(name = "Audit-${UUID.randomUUID()}", status = CrewStatus.ACTIVE, crewPin = "0123", crewPinHash = "unused")
        )
        val application = applications.saveAndFlush(
            MembershipApplication(account = accounts.findById(auditId).orElseThrow(), crew = crew, status = MembershipApplicationStatus.PENDING)
        )

        mvc.perform(delete("/api/admin/signup-audits/$auditId").header("Authorization", bearer(developer)))
            .andExpect(status().isOk)

        assertThat(accounts.findById(auditId).orElseThrow().status).isEqualTo(AccountStatus.DELETED)
        assertThat(socialIdentities.findAllByAccountId(auditId)).isEmpty()
        assertThat(verifiedPhones.findByAccountId(auditId)).isEmpty
        assertThat(applications.findById(application.id!!).orElseThrow().status).isEqualTo(MembershipApplicationStatus.CANCELED)
    }

    private fun createAudit(developer: Account): Long {
        val body = mvc.perform(post("/api/admin/signup-audits").header("Authorization", bearer(developer)))
            .andExpect(status().isCreated).andReturn().response.contentAsString
        return mapper.readTree(body).path("data").path("accountId").asLong()
    }

    private fun developer() = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        .also { whenever(developers.isDeveloper(it.id)).thenReturn(true) }

    private fun bearer(account: Account) = "Bearer ${jwt.generateAccessToken(account.id)}"

    companion object {
        private val mysql = IntegrationMySql("signup_audit_cleanup")
        @JvmStatic @DynamicPropertySource fun properties(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
}
