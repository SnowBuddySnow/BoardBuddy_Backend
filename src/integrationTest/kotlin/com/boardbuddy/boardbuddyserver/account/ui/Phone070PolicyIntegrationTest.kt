package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SignupPolicyRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDateTime

@SpringBootTest
@AutoConfigureMockMvc
class Phone070PolicyIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("phone_070_policy")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var schools: SchoolRepository
    @Autowired lateinit var phones: VerifiedPhoneIdentityRepository
    @Autowired lateinit var policies: SignupPolicyRepository
    @Autowired lateinit var verification: PhoneVerificationService
    @Autowired lateinit var jwt: FoundationJwtService
    @MockitoBean lateinit var developerAccess: SchoolManagementDeveloperAccess
    @MockitoBean lateinit var sender: PhoneVerificationSender

    @Test
    fun developerTogglePersistsAndGuardsNew070AdmissionsWhileKeepingExistingMembersAccessible() {
        var lastCode = ""
        doAnswer { lastCode = it.getArgument(1); null }.whenever(sender).sendVerificationCode(any(), any())
        mvc.perform(get("/api/signup-policy")).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.phone070Enabled").value(false))
        val developer = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val pending = accounts.saveAndFlush(Account())
        whenever(developerAccess.isDeveloper(developer.id)).thenReturn(true)
        mvc.perform(patch("/api/admin/signup-policy/PHONE_070").contentType(MediaType.APPLICATION_JSON)
            .content("""{"enabled":true,"version":null}""")).andExpect(status().isUnauthorized)
        update(pending, true, null).andExpect(status().isForbidden)
        assertThatThrownBy { verification.start(pending.id!!, "070-1000-0001") }
            .isInstanceOf(ForbiddenException::class.java)
        verifyNoInteractions(sender)
        // 010 remains available while 070 is disabled.
        verification.startGuestVerification("010-1000-0001")

        update(developer, true, null).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.version").value(0))
            .andExpect(jsonPath("$.data.phone070Enabled").value(true))
            .andExpect(jsonPath("$.data.regularEnabled").value(false))
            .andExpect(jsonPath("$.data.studentEnabled").value(true))
        assertThat(policies.findById(1L).orElseThrow().phone070Enabled).isTrue()
        mvc.perform(patch("/api/admin/signup-policy/REGULAR").header("Authorization", token(developer))
            .contentType(MediaType.APPLICATION_JSON).content("""{"enabled":true,"version":0}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.phone070Enabled").value(true))
        // Signup types and the phone toggle share the same optimistic version.
        update(developer, false, 0).andExpect(status().isConflict)
        val school = schools.saveAndFlush(School(name = "070 University"))
        val members = listOf("REGULAR", "KUSBF").mapIndexed { index, type ->
            val member = verifiedPending("+82701000000${index + 2}")
            complete(member, type, "070-1000-000${index + 2}", school.id!!).andExpect(status().isOk)
            member
        }
        val staleForm = verifiedPending("+827010000004")
        val started = verification.start(pending.id!!, "070-1000-0001")
        val startedCode = lastCode
        val guestStarted = verification.startGuestVerification("070-1000-0007")
        val guestCode = lastCode
        update(developer, false, 1).andExpect(status().isOk)
            .andExpect(jsonPath("$.data.phone070Enabled").value(false))
        assertThatThrownBy { verification.startGuestVerification("070-1000-0005") }
            .isInstanceOf(ForbiddenException::class.java)
        assertThatThrownBy { verification.confirm(pending.id!!, started.challengeId, startedCode) }
            .isInstanceOf(ForbiddenException::class.java)
        assertThatThrownBy { verification.confirmGuestVerification(guestStarted.challengeId, guestCode) }
            .isInstanceOf(ForbiddenException::class.java)
        complete(staleForm, "KUSBF", "070-1000-0004", school.id!!).andExpect(status().isForbidden)
        for (member in members) {
            mvc.perform(get("/api/users/me").header("Authorization", token(member))).andExpect(status().isOk)
        }
        // Existing active 070 identities can still be verified to link a new social login.
        verification.start(accounts.saveAndFlush(Account()).id!!, "070-1000-0002")
        assertThat(policies.findById(1L).orElseThrow().phone070Enabled).isFalse()
        update(developer, true, 2).andExpect(status().isOk)
        verification.startGuestVerification("070-1000-0006")
    }

    private fun verifiedPending(phone: String): Account {
        val account = accounts.saveAndFlush(Account())
        phones.saveAndFlush(VerifiedPhoneIdentity(account = account, normalizedPhoneNumber = phone, verifiedAt = LocalDateTime.now()))
        return account
    }

    private fun update(actor: Account, enabled: Boolean, version: Long?) = mvc.perform(
        patch("/api/admin/signup-policy/PHONE_070").header("Authorization", token(actor))
            .contentType(MediaType.APPLICATION_JSON).content("""{"enabled":$enabled,"version":$version}""")
    )

    private fun complete(account: Account, type: String, phone: String, schoolId: Long) = mvc.perform(
        put("/api/accounts/${account.id}/profile").header("Authorization", token(account))
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"userType":"$type","displayName":"070 Member","gender":"MALE","schoolId":$schoolId,"studentNumber":"001234","phoneNumber":"$phone"}""")
    )

    private fun token(account: Account) = "Bearer ${jwt.generateAccessToken(account.id!!)}"
}
