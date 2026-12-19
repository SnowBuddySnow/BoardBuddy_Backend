package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.SessionClient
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
    @Autowired private lateinit var refreshTokens: RefreshTokenService

    private val verifier = "v".repeat(20) + "-verifier._~" + "x".repeat(20)
    private val challenge = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

    private fun webSession(account: Account) = refreshTokens.issue(account.id!!, SessionClient.WEB)

    private fun create(refreshToken: String, codeChallenge: String = challenge) = mockMvc.perform(
        post("/api/auth/native-handoff")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"refreshToken":"$refreshToken","codeChallenge":"$codeChallenge"}""")
    )

    private fun redeem(code: String, codeVerifier: String = verifier) = mockMvc.perform(
        post("/api/auth/native-handoff/redeem")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"code":"$code","codeVerifier":"$codeVerifier"}""")
    )

    private fun codeFor(account: Account): String =
        JsonPath.read(create(webSession(account)).andExpect(status().isOk).andReturn().response.contentAsString, "$.data.code")

    private fun revokedSessions(account: Account, client: SessionClient) = jdbc.queryForObject(
        "SELECT COUNT(*) FROM refresh_sessions WHERE account_id=? AND client_type=? AND revoked_at IS NOT NULL",
        Int::class.java, account.id, client.name
    )

    @Test
    fun aWebSessionBecomesANativeSessionExactlyOnce() {
        val account = accounts.save(Account(status = AccountStatus.ACTIVE, userType = AccountType.REGULAR))
        val web = webSession(account)
        val code: String = JsonPath.read(create(web).andExpect(status().isOk).andReturn().response.contentAsString, "$.data.code")

        // The Web session is spent by the handoff and cannot start another one.
        assertThat(revokedSessions(account, SessionClient.WEB)).isEqualTo(1)
        create(web).andExpect(status().isUnauthorized)

        redeem(code)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.accountId").value(account.id!!))
            .andExpect(jsonPath("$.data.accessToken").isNotEmpty)
            .andExpect(jsonPath("$.data.refreshToken").isNotEmpty)
        assertThat(
            jdbc.queryForObject("SELECT COUNT(*) FROM refresh_sessions WHERE account_id=? AND client_type='NATIVE' AND revoked_at IS NULL", Int::class.java, account.id)
        ).isEqualTo(1)

        redeem(code).andExpect(status().isBadRequest)
    }

    @Test
    fun anAccessTokenOrANativeOrSignedOutSessionCannotStartAHandoff() {
        val account = accounts.save(Account(status = AccountStatus.ACTIVE, userType = AccountType.REGULAR))

        // A bearer access token is not a credential for this endpoint, and the old route is gone.
        mockMvc.perform(
            post("/api/auth/native-handoff")
                .header("Authorization", "Bearer ${jwt.generateAccessToken(account.id)}")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"codeChallenge":"$challenge"}""")
        ).andExpect(status().isUnauthorized)
        mockMvc.perform(
            post("/api/users/me/native-handoff")
                .header("Authorization", "Bearer ${jwt.generateAccessToken(account.id)}")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"codeChallenge":"$challenge"}""")
        ).andExpect(status().is4xxClientError)
        create(jwt.generateAccessToken(account.id)).andExpect(status().isUnauthorized)

        // A native session is refused and left alone.
        val native = refreshTokens.issue(account.id!!, SessionClient.NATIVE)
        create(native).andExpect(status().isUnauthorized)
        assertThat(revokedSessions(account, SessionClient.NATIVE)).isZero()

        // A signed-out Web session is refused.
        val signedOut = webSession(account)
        refreshTokens.revoke(signedOut)
        create(signedOut).andExpect(status().isUnauthorized)

        // A refresh token that was already rotated is a replay: the session is revoked for good.
        val replayed = webSession(account)
        val rotated = refreshTokens.rotate(replayed).refreshToken
        create(replayed).andExpect(status().isUnauthorized)
        create(rotated).andExpect(status().isUnauthorized)
    }

    @Test
    fun aWrongVerifierBurnsTheCodeAndOtherMisuseIsRefused() {
        val account = accounts.save(Account(status = AccountStatus.ACTIVE, userType = AccountType.REGULAR))
        val code = codeFor(account)
        redeem(code, codeVerifier = "w".repeat(43)).andExpect(status().isBadRequest)
        redeem(code).andExpect(status().isBadRequest)

        // Expired codes are refused.
        val late = codeFor(account)
        jdbc.update("UPDATE native_login_handoffs SET expires_at = NOW(6) - INTERVAL 1 MINUTE WHERE consumed_at IS NULL")
        redeem(late).andExpect(status().isBadRequest)

        // A malformed challenge or an unfinished signup is refused without spending the Web session.
        val web = webSession(account)
        create(web, codeChallenge = "short").andExpect(status().isBadRequest)
        val pending = accounts.save(Account(status = AccountStatus.PENDING_PROFILE))
        val pendingWeb = webSession(pending)
        create(pendingWeb).andExpect(status().isForbidden)
        assertThat(revokedSessions(pending, SessionClient.WEB)).isZero()
        // A legacy GENERAL member must pick Student or General on the Web first; the app has no such screen.
        val legacy = accounts.save(Account(status = AccountStatus.ACTIVE))
        val legacyWeb = webSession(legacy)
        create(legacyWeb).andExpect(status().isForbidden)
        assertThat(revokedSessions(legacy, SessionClient.WEB)).isZero()
        create(web).andExpect(status().isOk)
    }
}
