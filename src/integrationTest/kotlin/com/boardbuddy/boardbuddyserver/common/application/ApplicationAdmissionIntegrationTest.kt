package com.boardbuddy.boardbuddyserver.common.application

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.event.application.EventService
import com.boardbuddy.boardbuddyserver.event.domain.*
import com.boardbuddy.boardbuddyserver.event.ui.EventApiIntegrationTest
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.server.ResponseStatusException
import java.time.Duration
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
@Import(EventApiIntegrationTest.ScenarioClockConfiguration::class)
class ApplicationAdmissionIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("application_admission")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @Autowired lateinit var queue: ApplicationAdmissionService
    @Autowired lateinit var tx: TransactionTemplate
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var em: EntityManager
    @Autowired lateinit var events: EventService
    @Autowired lateinit var clock: EventApiIntegrationTest.ScenarioClock
    @Autowired lateinit var mvc: MockMvc
    @org.springframework.boot.test.web.server.LocalServerPort var port: Int = 0
    @Autowired lateinit var json: tools.jackson.databind.ObjectMapper
    @Autowired lateinit var jwt: FoundationJwtService
    private val join = ApplicationAdmissionService.Action.JOIN
    private val poll = ApplicationAdmissionService.Action.STATUS
    private val leave = ApplicationAdmissionService.Action.LEAVE
    @BeforeEach fun resetClock() = clock.reset()

    @Test fun `1000 concurrent enqueues deduplicate principals and preserve a single lease`() {
        val scope = UUID.randomUUID().toString()
        val executor = Executors.newFixedThreadPool(24)
        try {
            val futures = (0 until 1000).map { n ->
                executor.submit<ApplicationAdmissionService.View> { queue.update(scope, "person:${n % 100}", join) }
            }
            val results = futures.map { it.get(60, TimeUnit.SECONDS) }
            assertThat(results.groupBy { it.sequence }.size).isEqualTo(100)
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM application_admission_entries WHERE scope_key=?", Long::class.java, scope)).isEqualTo(100)
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM application_admission_entries WHERE scope_key=? AND status='ADMITTED'", Long::class.java, scope)).isEqualTo(1)
            val order = jdbc.queryForList("SELECT principal_key FROM application_admission_entries WHERE scope_key=? ORDER BY sequence_number", String::class.java, scope)
            order.forEachIndexed { index, principal ->
                assertThat(queue.update(scope, principal, poll).status).isEqualTo("ADMITTED")
                assertThat(queue.update(scope, principal, poll).sequence).isEqualTo(index + 1L)
                tx.executeWithoutResult { queue.requireTurn(scope, principal) }
            }
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM application_admission_entries WHERE scope_key=? AND status='COMPLETED'", Long::class.java, scope)).isEqualTo(100)
        } finally { executor.shutdownNow() }
    }

    @Test fun `leases expire, heartbeat does not extend admission, and rejoining loses old position`() {
        val scope = UUID.randomUUID().toString()
        queue.update(scope, "first", join)
        val second = queue.update(scope, "second", join)
        clock.advance(Duration.ofSeconds(29))
        assertThat(queue.update(scope, "first", poll).status).isEqualTo("ADMITTED")
        clock.advance(Duration.ofSeconds(1))
        assertThat(queue.update(scope, "first", poll).status).isEqualTo("EXPIRED")
        assertThat(queue.update(scope, "second", poll).status).isEqualTo("ADMITTED")
        assertThat(queue.update(scope, "first", join).sequence).isGreaterThan(second.sequence!!)
        queue.update(scope, "second", leave)
        assertThat(queue.update(scope, "first", poll).status).isEqualTo("ADMITTED")
        queue.update(scope, "stale", join)
        clock.advance(Duration.ofMinutes(3))
        assertThat(queue.update(scope, "stale", poll).status).isEqualTo("EXPIRED")
        assertThat(queue.update(scope, "new", join).status).isEqualTo("ADMITTED")
    }

    @Test fun `failed mutation rolls back completion and direct callers cannot jump the queue`() {
        val scope = UUID.randomUUID().toString()
        queue.update(scope, "head", join)
        assertThrows<IllegalStateException> { tx.executeWithoutResult { queue.requireTurn(scope, "head"); error("validation failed") } }
        assertThat(queue.update(scope, "head", poll).status).isEqualTo("ADMITTED")
        val ex = assertThrows<ResponseStatusException> { tx.executeWithoutResult { queue.requireTurn(scope, "outsider") } }
        assertThat(ex.statusCode.value()).isEqualTo(429)
        tx.executeWithoutResult { queue.requireTurn(scope, "head") }
        assertThat(queue.update(scope, "head", poll).status).isEqualTo("COMPLETED")
        // Different resources do not block one another.
        assertThat(queue.update("$scope:other", "outsider", join).status).isEqualTo("ADMITTED")
    }

    @Test fun `completion hands the turn over immediately and the next applicants poll faster`() {
        val scope = UUID.randomUUID().toString()
        queue.update(scope, "head", join)
        assertThat(queue.update(scope, "second", join).pollAfterMs).isEqualTo(500L)
        (3..5).forEach { assertThat(queue.update(scope, "p$it", join).pollAfterMs).isEqualTo(1000L) }
        assertThat(queue.update(scope, "p6", join).pollAfterMs).isEqualTo(2000L)
        tx.executeWithoutResult { queue.requireTurn(scope, "head") }
        val promoted = jdbc.queryForObject("SELECT principal_key FROM application_admission_entries WHERE scope_key=? AND status='ADMITTED'", String::class.java, scope)
        assertThat(promoted).isEqualTo("second")
    }

    @Test fun `event API gates direct joins and final capacity while retries remain idempotent`() {
        val ids = tx.execute {
            val first = Account(status = AccountStatus.ACTIVE).also(em::persist)
            val second = Account(status = AccountStatus.ACTIVE).also(em::persist)
            val hosts = EventOrganizerGroup(name = "Admission hosts").also(em::persist)
            val event = Event(title = "One seat", startsAt = LocalDateTime.now(clock).plusDays(1), capacity = 1,
                createdByUserId = first.id!!, organizerGroup = hosts, status = EventStatus.OPEN,
                visibilityType = VisibilityType.PUBLIC, joinPolicy = JoinPolicy.INSTANT, kusbfAssociated = false).also(em::persist)
            em.flush()
            Triple(first.id!!, second.id!!, event.id!!)
        }!!
        val (first, second, eventId) = ids
        mvc.perform(post("/api/events/$eventId/admission").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized)
        events.admissionStatus(first, eventId, join)
        events.admissionStatus(second, eventId, join)
        mvc.perform(post("/api/events/$eventId/join").header("Authorization", "Bearer ${jwt.generateAccessToken(second)}"))
            .andExpect(status().isTooManyRequests)
        val applied = events.joinEvent(first, eventId)
        assertThat(events.joinEvent(first, eventId).id).isEqualTo(applied.id)
        assertThat(events.admissionStatus(second, eventId, poll).status).isEqualTo("ADMITTED")
        assertThrows<IllegalStateException> { events.joinEvent(second, eventId) }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_participants WHERE event_id=?", Long::class.java, eventId)).isEqualTo(1)
        // A replay's explicit JOIN cannot strand an unused admitted lease.
        events.admissionStatus(first, eventId, join)
        assertThat(events.joinEvent(first, eventId).id).isEqualTo(applied.id)
        assertThat(queue.update(ApplicationAdmissionService.eventScope(eventId), ApplicationAdmissionService.accountPrincipal(first), poll).status).isEqualTo("COMPLETED")
    }
    @Test fun `actual HTTP burst authenticates, deduplicates retries, and supports leaving`() {
        val (accountId, eventId) = tx.execute {
            val account = Account(status = AccountStatus.ACTIVE).also(em::persist)
            val hosts = EventOrganizerGroup(name = "HTTP burst hosts").also(em::persist)
            val event = Event(title = "HTTP burst", startsAt = LocalDateTime.now(clock).plusDays(1), capacity = 10,
                createdByUserId = account.id!!, organizerGroup = hosts, status = EventStatus.OPEN,
                visibilityType = VisibilityType.PUBLIC, joinPolicy = JoinPolicy.INSTANT, kusbfAssociated = false).also(em::persist)
            em.flush(); account.id!! to event.id!!
        }!!
        val token = jwt.generateAccessToken(accountId)
        val client = java.net.http.HttpClient.newHttpClient()
        val url = java.net.URI("http://127.0.0.1:$port/api/events/$eventId/admission")
        val futures = (1..40).map {
            val request = java.net.http.HttpRequest.newBuilder(url).timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer $token").header("Content-Type", "application/json")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{}" )).build()
            client.sendAsync(request, java.net.http.HttpResponse.BodyHandlers.ofString())
        }
        val responses = futures.map { it.get(30, TimeUnit.SECONDS) }
        assertThat(responses.map { it.statusCode() }.toSet()).containsExactly(200)
        assertThat(responses.map { json.readTree(it.body()).path("data").path("sequence").asLong() }.toSet()).hasSize(1)
        val request = java.net.http.HttpRequest.newBuilder(url).header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json").POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"action\":\"LEAVE\"}")).build()
        val left = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString())
        assertThat(json.readTree(left.body()).path("data").path("status").asString()).isEqualTo("LEFT")
        client.close()
    }

}
