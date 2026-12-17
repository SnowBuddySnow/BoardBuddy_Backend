package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.SessionClient
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
class RefreshTokenIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("refresh_tokens")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var refresh: RefreshTokenService
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var json: ObjectMapper
    @Autowired lateinit var jdbc: JdbcTemplate

    private fun issue(): String = refresh.issue(accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE)).id!!)
    private fun rotate(value: String) = mvc.perform(post("/api/auth/refresh").header("Authorization", "Bearer $value"))

    @Test fun `rotation is unique and replay revokes the whole family durably`() {
        val first = issue()
        val result = rotate(first).andExpect(status().isOk).andReturn()
        val second = json.readTree(result.response.contentAsString).path("data").path("refreshToken").asString()
        assertThat(second).isNotEqualTo(first)
        assertThat(jdbc.queryForList("SELECT token_hash FROM refresh_tokens", String::class.java))
            .allMatch { it.matches(Regex("[0-9a-f]{64}")) }.doesNotContain(first, second)
        rotate(first).andExpect(status().isUnauthorized)
        // This second HTTP transaction proves that exception handling did not roll revocation back.
        rotate(second).andExpect(status().isUnauthorized)
    }

    @Test fun `logout is idempotent and revokes refresh without affecting another login`() {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val first = refresh.issue(account.id!!); val otherLogin = refresh.issue(account.id!!)
        repeat(2) {
            mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer $first")).andExpect(status().isNoContent)
        }
        rotate(first).andExpect(status().isUnauthorized)
        rotate(otherLogin).andExpect(status().isOk)
        rotate(jwt.generateAccessToken(account.id)).andExpect(status().isUnauthorized)
        // Old stateless tokens cannot silently become server-tracked sessions.
        rotate(jwt.generateRefreshToken(account.id)).andExpect(status().isUnauthorized)
    }

    @Test fun `concurrent refresh cannot spend the same token twice`() {
        val first = issue(); val start = CountDownLatch(1); val pool = Executors.newFixedThreadPool(2)
        try {
            val calls = (1..2).map { pool.submit(Callable {
                start.await(5, TimeUnit.SECONDS)
                rotate(first).andReturn().response.status
            }) }
            start.countDown()
            assertThat(calls.map { it.get(15, TimeUnit.SECONDS) }).containsExactlyInAnyOrder(200, 401)
        } finally { pool.shutdownNow() }
    }

    private fun lifetime(token: String): Duration = Duration.between(Instant.now(), jwt.getExpiration(token))
    private fun clientOf(token: String): String = jdbc.queryForObject(
        "SELECT s.client_type FROM refresh_sessions s JOIN refresh_tokens t ON t.session_id = s.id WHERE t.token_hash = SHA2(?, 256)",
        String::class.java, token
    )!!

    @Test fun `native sessions roll for thirty days while web sessions keep seven`() {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE)).id!!
        val web = refresh.issue(account, SessionClient.WEB)
        val native = refresh.issue(account, SessionClient.NATIVE)
        assertThat(lifetime(web)).isBetween(Duration.ofDays(7).minusMinutes(1), Duration.ofDays(7))
        assertThat(lifetime(native)).isBetween(Duration.ofDays(30).minusMinutes(1), Duration.ofDays(30))
        assertThat(clientOf(web)).isEqualTo("WEB")
        assertThat(clientOf(native)).isEqualTo("NATIVE")

        // Rotation stays in the same session, so the native lifetime keeps rolling forward.
        val rotated = json.readTree(rotate(native).andExpect(status().isOk).andReturn().response.contentAsString)
            .path("data").path("refreshToken").asString()
        assertThat(lifetime(rotated)).isBetween(Duration.ofDays(30).minusMinutes(1), Duration.ofDays(30))
        assertThat(clientOf(rotated)).isEqualTo("NATIVE")
    }

    @Test fun `the native client header marks a new session as native`() {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE)).id!!
        fun issueWith(header: String?): String {
            val request = MockHttpServletRequest().apply { header?.let { addHeader(SessionClient.HEADER, it) } }
            RequestContextHolder.setRequestAttributes(ServletRequestAttributes(request))
            try { return refresh.issue(account) } finally { RequestContextHolder.resetRequestAttributes() }
        }
        assertThat(clientOf(issueWith("native"))).isEqualTo("NATIVE")
        assertThat(clientOf(issueWith(null))).isEqualTo("WEB")
        assertThat(clientOf(refresh.issue(account))).isEqualTo("WEB")
    }
}
