package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import com.jayway.jsonpath.JsonPath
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.security.MessageDigest
import java.util.Base64

@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
class NativeLoginHandoffIntegrationTest {

    companion object {
        private val mysql = IntegrationMySql("native_login_handoffs")

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var jwt: FoundationJwtService
    @Autowired private lateinit var accounts: AccountRepository
    @Autowired private lateinit var jdbc: JdbcTemplate

    private val verifier = "v".repeat(20) + "-verifier._~" + "x".repeat(20)
    private val challenge = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

    private fun create(account: Account, codeChallenge: String = challenge) = mockMvc.perform(
        post("/api/users/me/native-handoff")
            .header("Authorization", "Bearer ${jwt.generateAccessToken(account.id)}")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"codeChallenge":"$codeChallenge"}""")
    )

    private fun redeem(code: String, codeVerifier: String = verifier) = mockMvc.perform(
        post("/api/auth/native-handoff/redeem")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"code":"$code","codeVerifier":"$codeVerifier"}""")
    )

    private fun codeFor(account: Account): String =
        JsonPath.read(create(account).andExpect(status().isOk).andReturn().response.contentAsString, "$.data.code")

    @Test
    fun aWebSignInBecomesANativeSessionExactlyOnce() {
        val account = accounts.save(Account(status = AccountStatus.ACTIVE))
        val code = codeFor(account)

        redeem(code)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.accountId").value(account.id!!))
            .andExpect(jsonPath("$.data.accessToken").isNotEmpty)
            .andExpect(jsonPath("$.data.refreshToken").isNotEmpty)
        assertThat(
            jdbc.queryForObject("SELECT client_type FROM refresh_sessions WHERE account_id=?", String::class.java, account.id)
        ).isEqualTo("NATIVE")

        redeem(code).andExpect(status().isBadRequest)
    }

    @Test
    fun aWrongVerifierBurnsTheCodeAndOtherMisuseIsRefused() {
        val account = accounts.save(Account(status = AccountStatus.ACTIVE))
        val code = codeFor(account)
        redeem(code, codeVerifier = "w".repeat(43)).andExpect(status().isBadRequest)
        redeem(code).andExpect(status().isBadRequest)

        // Expired codes are refused.
        val late = codeFor(account)
        jdbc.update("UPDATE native_login_handoffs SET expires_at = NOW(6) - INTERVAL 1 MINUTE WHERE consumed_at IS NULL")
        redeem(late).andExpect(status().isBadRequest)

        // Only signed-in, fully signed-up accounts can hand off, and only with a real challenge.
        create(account, codeChallenge = "short").andExpect(status().isBadRequest)
        create(accounts.save(Account(status = AccountStatus.PENDING_PROFILE))).andExpect(status().isForbidden)
        mockMvc.perform(
            post("/api/users/me/native-handoff").contentType(MediaType.APPLICATION_JSON).content("""{"codeChallenge":"$challenge"}""")
        ).andExpect(status().isUnauthorized)
    }
}
