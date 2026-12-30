package com.boardbuddy.boardbuddyserver.common.filter

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.SmtpSchoolEmailVerificationSender
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.health.registry.HealthContributorRegistry
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

// School e-mail is on and its mail server refuses connections, as in an outage.
@SpringBootTest(properties = [
    "boardbuddy.background-jobs.enabled=false",
    "SCHOOL_EMAIL_SMTP_ENABLED=true",
    "spring.mail.host=127.0.0.1",
    "spring.mail.port=1"
])
@AutoConfigureMockMvc
class HttpAccessLogIntegrationTest {

    companion object {
        private val mysql = IntegrationMySql("http_access_log")
        private val LOWERCASE_UUID_REGEX = Regex(
            "^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$"
        )

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            mysql.register(registry)
            // Override the shared fixture's disabled sender only in this context.
            registry.add("boardbuddy.auth.school-email-verification.smtp.enabled") { "true" }
        }
    }

    @Autowired
    private lateinit var mvc: MockMvc

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var jwt: FoundationJwtService

    private lateinit var accessLogger: Logger
    private var previousLevel: Level? = null
    private lateinit var appender: ListAppender<ILoggingEvent>

    @BeforeEach
    fun setUp() {
        jdbc.update(
            "INSERT IGNORE INTO accounts (id, public_code, status) VALUES (910001, 'USACCLOG001', 'ACTIVE')"
        )
        accessLogger = LoggerFactory.getLogger(HttpAccessLogFilter::class.java) as Logger
        previousLevel = accessLogger.level
        accessLogger.level = Level.INFO
        appender = ListAppender<ILoggingEvent>().apply { start() }
        accessLogger.addAppender(appender)
        MDC.clear()
    }

    @AfterEach
    fun tearDown() {
        accessLogger.detachAppender(appender)
        appender.stop()
        accessLogger.level = previousLevel
        MDC.clear()
    }

    @Test
    fun `normalizes canonical UUID header, replaces non-UUID values, cleans MDC, and logs matched MVC route patterns without raw tokens`() {
        val rawUpperUuid = "550E8400-E29B-41D4-A716-446655440000"
        val normalizedUuid = "550e8400-e29b-41d4-a716-446655440000"

        mvc.perform(
            get("/api/feature-flags")
                .header(RequestIdFilter.HEADER, rawUpperUuid)
        )
            .andExpect(status().isOk)
            .andExpect(header().string(RequestIdFilter.HEADER, normalizedUuid))

        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull()
        assertThat(appender.list).hasSize(1)
        val okEvent = appender.list.single()
        assertThat(okEvent.level).isEqualTo(Level.INFO)
        assertThat(okEvent.mdcPropertyMap[RequestIdFilter.MDC_KEY]).isEqualTo(normalizedUuid)
        assertThat(okEvent.formattedMessage)
            .contains("method=GET")
            .contains("path=/api/feature-flags")
            .contains("status=200")
            .contains("requestId=$normalizedUuid")

        // Authenticated request to an invitation endpoint carrying a live secret token path variable
        // and a PII-bearing X-Request-Id header
        appender.list.clear()
        val bearer = "Bearer ${jwt.generateAccessToken(910001)}"
        val mvcResult = mvc.perform(
            get("/api/season-house-invitations/secret-invite-tok-123/preview")
                .header("Authorization", bearer)
                .header(RequestIdFilter.HEADER, "victim@example.com")
        )
            .andExpect(status().isNotFound)
            .andReturn()

        val generatedRequestId = mvcResult.response.getHeader(RequestIdFilter.HEADER)
        assertThat(generatedRequestId).isNotNull()
        assertThat(LOWERCASE_UUID_REGEX.matches(generatedRequestId!!)).isTrue()
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull()

        assertThat(appender.list).hasSize(1)
        val inviteEvent = appender.list.single()
        assertThat(inviteEvent.level).isEqualTo(Level.WARN)
        assertThat(inviteEvent.formattedMessage)
            .contains("method=GET")
            .contains("path=/api/season-house-invitations/{token}/preview")
            .contains("status=404")
            .contains("requestId=$generatedRequestId")
            .doesNotContain("secret-invite-tok-123")
            .doesNotContain("victim@example.com")
    }

    @Test
    fun `unauthenticated 401 and forbidden 403 security rejections emit exactly one sanitized log with rejected token`() {
        val unauthResult = mvc.perform(
            get("/api/season-house-invitations/secret-unauth-tok-401/preview")
        )
            .andExpect(status().isUnauthorized)
            .andReturn()

        val unauthRequestId = unauthResult.response.getHeader(RequestIdFilter.HEADER)
        assertThat(unauthRequestId).isNotNull()
        assertThat(LOWERCASE_UUID_REGEX.matches(unauthRequestId!!)).isTrue()
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull()
        assertThat(appender.list).hasSize(1)

        val unauthEvent = appender.list.single()
        assertThat(unauthEvent.level).isEqualTo(Level.WARN)
        assertThat(unauthEvent.formattedMessage)
            .contains("method=GET")
            .contains("path=<rejected>")
            .contains("status=401")
            .contains("requestId=$unauthRequestId")
            .doesNotContain("secret-unauth-tok-401")
            .doesNotContain("season-house-invitations")

        appender.list.clear()
        val bearer = "Bearer ${jwt.generateAccessToken(910001)}"
        val unauthorizedScrapeResult = mvc.perform(
            get("/actuator/prometheus")
                .header("Authorization", bearer)
        )
            .andExpect(status().isUnauthorized)
            .andReturn()

        val scrapeRequestId = unauthorizedScrapeResult.response.getHeader(RequestIdFilter.HEADER)
        assertThat(scrapeRequestId).isNotNull()
        assertThat(LOWERCASE_UUID_REGEX.matches(scrapeRequestId!!)).isTrue()
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull()
        assertThat(appender.list).hasSize(1)

        val scrapeEvent = appender.list.single()
        assertThat(scrapeEvent.level).isEqualTo(Level.WARN)
        assertThat(scrapeEvent.formattedMessage)
            .contains("method=GET")
            .contains("path=<rejected>")
            .contains("status=401")
            .contains("requestId=$scrapeRequestId")

        appender.list.clear()
        val forbiddenResult = mvc.perform(
            get("/api/operator/feature-flags")
                .header("Authorization", bearer)
        )
            .andExpect(status().isForbidden)
            .andReturn()

        val forbiddenRequestId = forbiddenResult.response.getHeader(RequestIdFilter.HEADER)
        assertThat(forbiddenRequestId).isNotNull()
        assertThat(LOWERCASE_UUID_REGEX.matches(forbiddenRequestId!!)).isTrue()
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull()
        assertThat(appender.list).hasSize(1)

        val forbiddenEvent = appender.list.single()
        assertThat(forbiddenEvent.level).isEqualTo(Level.WARN)
        assertThat(forbiddenEvent.formattedMessage)
            .contains("method=GET")
            .contains("path=/api/operator/feature-flags")
            .contains("status=403")
            .contains("requestId=$forbiddenRequestId")
    }

    @Test
    fun `unmatched 404 route emits exactly one sanitized log with unmatched token and zero leaked path segments`() {
        val notFoundResult = mvc.perform(
            get("/api/auth/nonexistent/secret-probe-404")
        )
            .andExpect(status().isNotFound)
            .andReturn()

        val requestId = notFoundResult.response.getHeader(RequestIdFilter.HEADER)
        assertThat(requestId).isNotNull()
        assertThat(LOWERCASE_UUID_REGEX.matches(requestId!!)).isTrue()
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull()
        assertThat(appender.list).hasSize(1)

        val event = appender.list.single()
        assertThat(event.level).isEqualTo(Level.WARN)
        assertThat(event.formattedMessage)
            .contains("method=GET")
            .contains("path=<unmatched>")
            .contains("status=404")
            .contains("requestId=$requestId")
            .doesNotContain("secret-probe-404")
            .doesNotContain("nonexistent")
    }

    @Test
    fun `backend stays healthy while the mail server is down`(
        @Autowired sender: SchoolEmailVerificationSender,
        @Autowired health: HealthContributorRegistry
    ) {
        assertThat(sender).isInstanceOf(SmtpSchoolEmailVerificationSender::class.java)
        assertThat(health.getContributor("mail")).isNull()
        for (path in listOf("/actuator/health", "/actuator/health/readiness")) {
            mvc.perform(get(path))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("UP"))
        }
    }

    @Test
    fun `healthy actuator health probe is suppressed at INFO`() {
        mvc.perform(get("/actuator/health"))
            .andExpect(status().isOk)

        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull()
        assertThat(appender.list).isEmpty()
    }
}
