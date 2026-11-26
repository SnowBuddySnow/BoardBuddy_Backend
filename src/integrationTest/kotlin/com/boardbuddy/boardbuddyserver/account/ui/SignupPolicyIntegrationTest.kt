package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.School
import com.boardbuddy.boardbuddyserver.account.domain.VerifiedPhoneIdentity
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDateTime

@SpringBootTest
@AutoConfigureMockMvc
class SignupPolicyIntegrationTest {
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var profiles: AccountProfileRepository
    @Autowired lateinit var schools: SchoolRepository
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var phones: VerifiedPhoneIdentityRepository
    @MockitoBean lateinit var developerAccess: SchoolManagementDeveloperAccess

    @Test
    fun signupPolicyIsEnforcedThroughHttpAndMySqlWithoutLockingOutExistingMembers() {
        mvc.perform(get("/api/signup-policy"))
            .andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.regularEnabled").value(false))
            .andExpect(jsonPath("$.data.studentEnabled").value(true))
        mvc.perform(patch("/api/admin/signup-policy/REGULAR").contentType(MediaType.APPLICATION_JSON)
            .content("""{"enabled":true,"version":null}"""))
            .andExpect(status().isUnauthorized)

        for (type in listOf("REGULAR", "GENERAL", null)) {
            val account = accounts.saveAndFlush(Account())
            val field = type?.let { "\"userType\":\"$it\"," } ?: ""
            mvc.perform(put("/api/accounts/${account.id}/profile")
                .header("Authorization", token(account)).contentType(MediaType.APPLICATION_JSON)
                .content("""{${field}"displayName":"Blocked","gender":"MALE","phoneNumber":"010-1234-5678"}"""))
                .andExpect(status().isForbidden)
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("일반회원 신규 가입")))
            assertThat(profiles.existsById(account.id!!)).isFalse()
            assertThat(accounts.findById(account.id!!).get().status).isEqualTo(AccountStatus.PENDING_PROFILE)
        }

        val student = accounts.saveAndFlush(Account())
        val school = schools.saveAndFlush(School(name = "Signup University"))
        phones.saveAndFlush(VerifiedPhoneIdentity(account = student, normalizedPhoneNumber = "+821010000001", verifiedAt = LocalDateTime.now()))
        mvc.perform(put("/api/accounts/${student.id}/profile")
            .header("Authorization", token(student)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"userType":"KUSBF","displayName":"Student","schoolId":${school.id},"studentNumber":"001234","gender":"MALE","phoneNumber":"010-1000-0001"}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.userType").value("KUSBF"))

        mvc.perform(patch("/api/admin/signup-policy/REGULAR")
            .header("Authorization", token(student)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"enabled":true,"version":null}"""))
            .andExpect(status().isForbidden)

        val developer = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        whenever(developerAccess.isDeveloper(developer.id)).thenReturn(true)
        mvc.perform(patch("/api/admin/signup-policy/REGULAR")
            .header("Authorization", token(developer)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"enabled":true,"version":null}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.version").value(0))

        val regular = accounts.saveAndFlush(Account())
        phones.saveAndFlush(VerifiedPhoneIdentity(account = regular, normalizedPhoneNumber = "+821010000002", verifiedAt = LocalDateTime.now()))
        mvc.perform(put("/api/accounts/${regular.id}/profile")
            .header("Authorization", token(regular)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"userType":"REGULAR","displayName":"Reopened","gender":"MALE","phoneNumber":"010-1000-0002"}"""))
            .andExpect(status().isOk)
        mvc.perform(patch("/api/admin/signup-policy/KUSBF")
            .header("Authorization", token(developer)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"enabled":false,"version":0}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.version").value(1))
        mvc.perform(patch("/api/admin/signup-policy/REGULAR")
            .header("Authorization", token(developer)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"enabled":false,"version":1}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.version").value(2))

        val pausedStudent = accounts.saveAndFlush(Account())
        mvc.perform(put("/api/accounts/${pausedStudent.id}/profile")
            .header("Authorization", token(pausedStudent)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"userType":"KUSBF","displayName":"Paused","gender":"MALE","phoneNumber":"010-1234-5678"}"""))
            .andExpect(status().isForbidden)
        for (existing in listOf(student, regular)) {
            mvc.perform(get("/api/users/me").header("Authorization", token(existing)))
                .andExpect(status().isOk)
        }
        mvc.perform(patch("/api/admin/signup-policy/REGULAR")
            .header("Authorization", token(developer)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"enabled":true,"version":0}"""))
            .andExpect(status().isConflict)
        mvc.perform(patch("/api/admin/signup-policy/REGULAR")
            .header("Authorization", token(developer)).contentType(MediaType.APPLICATION_JSON)
            .content("""{"version":2}"""))
            .andExpect(status().isBadRequest)
    }

    private fun token(account: Account) = "Bearer ${jwt.generateAccessToken(account.id!!)}"

    companion object {
        private val mysql = IntegrationMySql("signup_policy")
        @JvmStatic @DynamicPropertySource fun properties(registry: DynamicPropertyRegistry) = mysql.register(registry)
        @JvmStatic @AfterAll fun cleanup() = mysql.close()
    }
}
