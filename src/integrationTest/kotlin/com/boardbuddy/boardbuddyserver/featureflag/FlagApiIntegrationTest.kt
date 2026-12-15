package com.boardbuddy.boardbuddyserver.featureflag

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.bind.annotation.*
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false", "boardbuddy.school-management.developer-account-ids=900001"])
@AutoConfigureMockMvc
@Import(FlagApiIntegrationTest.Fixtures::class, FlagApiIntegrationTest.GuardedController::class)
class FlagApiIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("feature_flags")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @TestConfiguration
    class Fixtures {
        @Bean @Primary fun scenarioRegistry() = FlagRegistry(FlagRegistryDocument(
            listOf(
                FlagDefinition("test-release", FlagKind.RELEASE, true, "test-owner", 1, "2027-01-01"),
                FlagDefinition(OpsFlags.SMS_VERIFICATION, FlagKind.OPS),
                FlagDefinition(OpsFlags.EVENT_CONSENT_EXPIRATION, FlagKind.OPS),
                // Real routes guard this key; startup validation needs it registered. Private so public-output assertions stay focused.
                FlagDefinition(ReleaseFlags.CLEANING_DRAW, FlagKind.RELEASE, false, "test-owner", 135, "2027-03-31")
            ), listOf(RetiredFlag("old-public", true, true), RetiredFlag("old-private", false))
        ), false)
    }

    @RestController
    @RequestMapping("/api/test-flag-guard")
    @RequiresFeature("test-release")
    class GuardedController {
        @GetMapping fun read() = mapOf("available" to true)
        @PostMapping fun create(@RequestBody body: Map<String, String>) = body
    }

    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var store: FlagStore
    @Autowired lateinit var flags: FeatureFlags
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var transaction: TransactionTemplate
    @Autowired @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
    lateinit var mappings: RequestMappingHandlerMapping

    @BeforeEach @AfterEach fun reset() {
        jdbc.update("DELETE FROM feature_flag_audit_logs")
        jdbc.update("DELETE FROM feature_flags")
        jdbc.update("INSERT IGNORE INTO accounts (id, public_code, status) VALUES (900001, 'USTEST00001', 'ACTIVE'), (900002, 'USTEST00002', 'ACTIVE')")
        flags.cache.expire()
    }

    private fun bearer(actor: Long = 900001) = "Bearer ${jwt.generateAccessToken(actor)}"
    private fun putFlag(enabled: Boolean, expected: Boolean, reason: String = "launch", actor: Long = 900001) = put("/api/operator/feature-flags/test-release")
        .header("Authorization", bearer(actor)).contentType(MediaType.APPLICATION_JSON)
        .content("""{"enabled":$enabled,"expectedEnabled":$expected,"reason":"$reason"}""")

    @Test fun `public output hides OPS and retains final values without inserting defaults`() {
        mvc.perform(get("/api/feature-flags"))
            .andExpect(status().isOk).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.flags.test-release").value(false))
            .andExpect(jsonPath("$.flags.old-public").value(true))
            .andExpect(jsonPath("$.flags.sms-verification").doesNotExist())
            .andExpect(jsonPath("$.flags.old-private").doesNotExist())
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM feature_flags", Long::class.java)).isZero()
    }

    @Test fun `operator endpoints require authenticated developer access including audit reads`() {
        mvc.perform(get("/api/operator/feature-flags")).andExpect(status().isUnauthorized)
            .andExpect(header().string("Cache-Control", "no-store"))
        listOf(get("/api/operator/feature-flags"), get("/api/operator/feature-flags/test-release/audit-logs")).forEach {
            mvc.perform(it.header("Authorization", bearer(900002))).andExpect(status().isForbidden)
                .andExpect(header().string("Cache-Control", "no-store"))
        }
        mvc.perform(putFlag(true, false, actor = 900002)).andExpect(status().isForbidden)
        mvc.perform(get("/api/operator/feature-flags").header("Authorization", bearer()))
            .andExpect(status().isOk).andExpect(jsonPath("$.flags[?(@.key == 'test-release')].source").value("DEFAULT"))
    }

    @Test fun `deployment inventory requires developer access and contains only effective boolean controls`() {
        mvc.perform(get("/api/operator/developer-controls")).andExpect(status().isUnauthorized)
            .andExpect(header().string("Cache-Control", "no-store"))
        mvc.perform(get("/api/operator/developer-controls").header("Authorization", bearer(900002)))
            .andExpect(status().isForbidden).andExpect(header().string("Cache-Control", "no-store"))
        mvc.perform(get("/api/operator/developer-controls").header("Authorization", bearer()))
            .andExpect(status().isOk).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.environment").value("ci"))
            .andExpect(jsonPath("$.settings.backgroundJobs").value(false))
            .andExpect(jsonPath("$.settings.smsTransport").value(false))
            .andExpect(jsonPath("$.settings.schoolEmailTransport").value(false))
            .andExpect(jsonPath("$.settings.length()").value(8))
            .andExpect(jsonPath("$.settings.apiKey").doesNotExist())
            .andExpect(jsonPath("$.settings.apiSecret").doesNotExist())
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/operator/developer-controls")
            .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isMethodNotAllowed)
        assertThat(store.load()).isEmpty()
    }

    @Test fun `changes trim reason audit default no-op conflict and invalidate local cache`() {
        assertThat(flags.isEnabled("test-release")).isFalse()
        mvc.perform(putFlag(false, false)).andExpect(status().isOk).andExpect(jsonPath("$.changed").value(false))
        assertThat(store.load()).isEmpty()
        mvc.perform(putFlag(true, false, "  launch  ")).andExpect(status().isOk).andExpect(jsonPath("$.changed").value(true))
        assertThat(flags.isEnabled("test-release")).isTrue()
        mvc.perform(putFlag(true, true)).andExpect(status().isOk).andExpect(jsonPath("$.changed").value(false))
        mvc.perform(putFlag(false, false)).andExpect(status().isConflict)
        val audit = store.audit("test-release", 200).single()
        assertThat(audit.previousEnabled).isFalse()
        assertThat(audit.newEnabled).isTrue()
        assertThat(audit.reason).isEqualTo("launch")
        assertThat(audit.changedBy).isEqualTo(900001)
        mvc.perform(putFlag(false, true)).andExpect(status().isOk)
        assertThat(store.audit("test-release", 200).map { it.newEnabled }).containsExactly(false, true)
        mvc.perform(get("/api/operator/feature-flags/test-release/audit-logs").header("Authorization", bearer()))
            .andExpect(status().isOk).andExpect(jsonPath("$.auditLogs.length()").value(2))
    }

    @Test fun `invalid reasons keys null booleans and audit limits are rejected without writes`() {
        mvc.perform(putFlag(true, false, " ")).andExpect(status().isBadRequest)
        mvc.perform(putFlag(true, false, "x".repeat(501))).andExpect(status().isBadRequest)
        listOf("old-public", "typo").forEach { key ->
            mvc.perform(put("/api/operator/feature-flags/$key").header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON).content("""{"enabled":true,"expectedEnabled":false,"reason":"test"}"""))
                .andExpect(status().isNotFound)
        }
        mvc.perform(put("/api/operator/feature-flags/test-release").header("Authorization", bearer())
            .contentType(MediaType.APPLICATION_JSON).content("""{"enabled":null,"reason":"test"}"""))
            .andExpect(status().isBadRequest)
        mvc.perform(get("/api/operator/feature-flags/test-release/audit-logs?limit=201").header("Authorization", bearer()))
            .andExpect(status().isBadRequest)
        assertThat(store.load()).isEmpty()
    }

    @Test fun `absent row changes serialize and only one expected value wins`() {
        val executor = Executors.newFixedThreadPool(12)
        val start = CountDownLatch(1)
        try {
            val results = (1..12).map { executor.submit<Int> {
                start.await()
                try { store.change("test-release", false, true, false, 900001, "race"); 200 }
                catch (failure: FlagException) { failure.status }
            } }
            start.countDown()
            assertThat(results.map { it.get(15, TimeUnit.SECONDS) }).containsExactlyInAnyOrderElementsOf(listOf(200) + List(11) { 409 })
            assertThat(store.audit("test-release", 200)).hasSize(1)
        } finally { executor.shutdownNow() }
    }

    @Test fun `audit insertion failure rolls back value and releases the session lock`() {
        assertThrows<java.sql.SQLException> { store.change("test-release", false, true, false, 900001, "") }
        assertThat(store.load()).isEmpty()
        assertThat(store.audit("test-release", 200)).isEmpty()
        assertThat(store.change("test-release", false, true, false, 900001, "retry").changed).isTrue()
    }

    @Test fun `snapshot reads and operator commits are independent of caller rollback`() {
        transaction.executeWithoutResult { status ->
            store.change("test-release", false, true, false, 900001, "independent")
            flags.cache.expire()
            assertThat(flags.isEnabled("test-release")).isTrue()
            status.setRollbackOnly()
        }
        assertThat(store.load()["test-release"]).isTrue()
    }

    @Test fun `all guarded fixture routes reject OFF before parsing bodies and restore when ON`() {
        val guarded = mappings.handlerMethods.filterValues { it.beanType == GuardedController::class.java }
        assertThat(guarded).hasSize(2)
        guarded.forEach { (mapping, _) ->
            mapping.patternValues.forEach { path ->
                mapping.methodsCondition.methods.forEach { method ->
                    mvc.perform(request(org.springframework.http.HttpMethod.valueOf(method.name), path)
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content("invalid-json"))
                        .andExpect(status().isNotFound).andExpect(jsonPath("$.message").value("FEATURE_NOT_AVAILABLE"))
                }
            }
        }
        mvc.perform(putFlag(true, false)).andExpect(status().isOk)
        mvc.perform(get("/api/test-flag-guard").header("Authorization", bearer())).andExpect(status().isOk)
        mvc.perform(post("/api/test-flag-guard").header("Authorization", bearer())
            .contentType(MediaType.APPLICATION_JSON).content("""{"valid":"body"}"""))
            .andExpect(status().isOk)
    }
}
