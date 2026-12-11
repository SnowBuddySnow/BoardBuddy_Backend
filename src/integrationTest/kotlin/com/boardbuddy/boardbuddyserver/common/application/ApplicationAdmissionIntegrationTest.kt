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
import org.junit.jupiter.api.Assertions.assertEquals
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

/** Three places in the room so batches, queues and hand-overs are visible with few applicants. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["boardbuddy.background-jobs.enabled=false", "boardbuddy.admission.concurrent=3"])
@AutoConfigureMockMvc
@Import(EventApiIntegrationTest.ScenarioClockConfiguration::class)
class ApplicationAdmissionIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("application_admission")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
        private const val ROOM = 3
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

    private fun count(scope: String, status: String) = jdbc.queryForObject(
        "SELECT COUNT(*) FROM application_admission_entries WHERE scope_key=? AND status=?", Long::class.java, scope, status)!!

    private fun rejected(block: () -> Unit) = assertThrows<ResponseStatusException>(block).statusCode.value()

    @Test fun `1000 concurrent joins deduplicate principals, admit exactly N, and drain in arrival order`() {
        val scope = UUID.randomUUID().toString()
        val executor = Executors.newFixedThreadPool(24)
        try {
            val futures = (0 until 1000).map { n ->
                val principal = "person:${n % 100}"
                executor.submit<Pair<String, ApplicationAdmissionService.View>> { principal to queue.update(scope, principal, join) }
            }
            val results = futures.map { it.get(60, TimeUnit.SECONDS) }
            // Every retry of one principal shares a single place.
            assertThat(results.groupBy({ it.first }, { it.second.sequence }).values.map { it.toSet().size }.toSet()).containsExactly(1)
            assertThat(results.map { it.second.sequence }.toSet()).hasSize(100)
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM application_admission_entries WHERE scope_key=?", Long::class.java, scope)).isEqualTo(100)
            val order = jdbc.queryForList("SELECT principal_key FROM application_admission_entries WHERE scope_key=? ORDER BY queue_order", String::class.java, scope)
            // Concurrent joins commit in any order, so the first batch is whoever was visible then.
            // One poll settles the room; from there every batch follows arrival order exactly.
            queue.update(scope, order.last(), poll)
            assertThat(count(scope, "ADMITTED")).isEqualTo(ROOM.toLong())
            var remaining = order
            var batch = 0
            while (remaining.isNotEmpty()) {
                val admitted = jdbc.queryForList("SELECT principal_key FROM application_admission_entries WHERE scope_key=? AND status='ADMITTED'", String::class.java, scope)
                assertThat(admitted).describedAs("batch $batch").hasSize(minOf(ROOM, remaining.size))
                if (batch > 0) assertThat(admitted).describedAs("batch $batch").containsExactlyInAnyOrderElementsOf(remaining.take(ROOM))
                admitted.forEach { principal ->
                    val view = queue.update(scope, principal, poll)
                    assertThat(view.status).isEqualTo("ADMITTED")
                    queue.requireTicket(scope, principal, view.ticket)
                }
                // Leaving hands the places to the next batch.
                admitted.forEach { queue.update(scope, it, leave) }
                remaining = remaining - admitted.toSet()
                batch++
            }
            assertThat(count(scope, "LEFT")).isEqualTo(100)
        } finally { executor.shutdownNow() }
    }

    @Test fun `the room admits at once while it has space and queues only when full`() {
        val scope = UUID.randomUUID().toString()
        val inside = listOf("a", "b", "c").map { queue.update(scope, it, join) }
        assertThat(inside.map { it.status }).containsOnly("ADMITTED")
        assertThat(inside.map { it.ticket }).doesNotContainNull()
        assertThat(inside.first().expiresAt).isEqualTo(clock.millis() + Duration.ofMinutes(10).toMillis())
        val d = queue.update(scope, "d", join)
        assertThat(d.status).isEqualTo("WAITING")
        assertThat(d.position).isEqualTo(1)
        assertThat(d.ticket).isNull()
        assertThat(queue.update(scope, "e", join).position).isEqualTo(2)
        // Without a ticket nobody overtakes the people waiting; an idle room still lets older clients in.
        assertThat(rejected { queue.requireTicket(scope, "d", null) }).isEqualTo(429)
        queue.requireTicket(scope, "a", inside.first().ticket)
        queue.requireTicket("$scope:idle", "anyone", null)
        queue.update(scope, "a", leave)
        assertThat(queue.update(scope, "d", poll).status).isEqualTo("ADMITTED")
        assertThat(queue.update(scope, "e", poll).position).isEqualTo(1)
        // An admitted applicant polling again keeps the same lease and ticket expiry.
        clock.advance(Duration.ofMinutes(1))
        assertThat(queue.update(scope, "b", join).expiresAt).isEqualTo(inside[1].expiresAt)
    }

    @Test fun `leases end after ten minutes, waiters who stop polling lose their place, and rejoining goes to the tail`() {
        val scope = UUID.randomUUID().toString()
        val first = queue.update(scope, "first", join)
        listOf("b", "c").forEach { queue.update(scope, it, join) }
        val waiting = queue.update(scope, "waiting", join)
        val stale = queue.update(scope, "stale", join)
        assertThat(stale.position).isEqualTo(2)
        repeat(9) {
            clock.advance(Duration.ofMinutes(1))
            assertThat(queue.update(scope, "waiting", poll).status).isEqualTo("WAITING")
        }
        assertThat(queue.update(scope, "stale", poll).status).isEqualTo("EXPIRED")
        clock.advance(Duration.ofSeconds(59))
        assertThat(queue.update(scope, "first", poll).status).isEqualTo("ADMITTED")
        queue.requireTicket(scope, "first", first.ticket)
        clock.advance(Duration.ofSeconds(1))
        assertThat(queue.update(scope, "first", poll).status).isEqualTo("EXPIRED")
        assertThat(rejected { queue.requireTicket(scope, "first", first.ticket) }).isEqualTo(429)
        assertThat(queue.update(scope, "waiting", poll).status).isEqualTo("ADMITTED")
        assertThat(queue.update(scope, "first", join).sequence).isGreaterThan(waiting.sequence!!)
        assertThat(queue.update(scope, "stale", join).sequence).isGreaterThan(stale.sequence!!)
    }

    @Test fun `tickets are bound to the queue, the applicant and the expiry`() {
        val scope = UUID.randomUUID().toString()
        listOf("a", "b", "c").forEach { queue.update(scope, it, join) }
        queue.update(scope, "waiting", join)
        val ticket = queue.update(scope, "a", poll).ticket!!
        assertThat(rejected { queue.requireTicket(scope, "b", ticket) }).isEqualTo(429)
        assertThat(rejected { queue.requireTicket("$scope:other", "a", ticket) }).isEqualTo(429)
        val (version, payload, signature) = ticket.split('.')
        val forged = String(java.util.Base64.getUrlDecoder().decode(payload)).replace("\u0000a\u0000", "\u0000b\u0000")
        val forgedTicket = "$version.${java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(forged.toByteArray())}.$signature"
        assertThat(rejected { queue.requireTicket(scope, "b", forgedTicket) }).isEqualTo(429)
        assertThat(rejected { queue.requireTicket(scope, "a", "v1.garbage") }).isEqualTo(429)
        assertThat(rejected { queue.requireTicket(scope, "a", "x".repeat(600)) }).isEqualTo(429)
    }

    @Test fun `arrivals before opening are shuffled at the opening instant and cannot reroll their order`() {
        val scope = UUID.randomUUID().toString()
        val opensAt = clock.millis() + Duration.ofMinutes(10).toMillis()
        val tooEarly = assertThrows<IllegalStateException> { queue.update(scope, "too-early", join, clock.millis() + Duration.ofMinutes(31).toMillis()) }
        // Shown to members as-is, so it must be Korean.
        assertEquals("아직 신청을 받지 않아요. 신청 시작 30분 전부터 대기할 수 있어요.", tooEarly.message)
        val early = (1..20).map { "early-$it" }
        early.forEach {
            val view = queue.update(scope, it, join, opensAt)
            assertThat(view.status).isEqualTo("WAITING")
            assertThat(view.position).isNull()
            assertThat(view.opensAt).isEqualTo(opensAt)
        }
        fun orderOf(principal: String) = jdbc.queryForObject(
            "SELECT queue_order FROM application_admission_entries WHERE scope_key=? AND principal_key=?", Long::class.java, scope, principal)!!
        val drawn = orderOf("early-5")
        queue.update(scope, "early-5", leave)
        queue.update(scope, "early-5", join, opensAt)
        assertThat(orderOf("early-5")).isEqualTo(drawn)
        // Nobody is admitted and nothing can be applied before opening.
        repeat(10) {
            assertThat(count(scope, "ADMITTED")).isZero()
            clock.advance(Duration.ofMinutes(1))
            early.forEach { queue.update(scope, it, poll, opensAt) }
        }
        val late = queue.update(scope, "late", join)
        assertThat(late.status).isEqualTo("WAITING")
        assertThat(late.position).isEqualTo(early.size - ROOM + 1L)
        val expected = early.sortedBy(::orderOf)
        assertThat(expected).isNotEqualTo(early)
        assertThat(expected.take(ROOM).map { queue.update(scope, it, poll).status }).containsOnly("ADMITTED")
        assertThat(expected.drop(ROOM).map { queue.update(scope, it, poll).position }).isEqualTo((1L..(early.size - ROOM)).toList())
    }

    @Test fun `event API lets an idle room through, requires a ticket while people wait, and capacity still decides`() {
        val ids = tx.execute {
            val accounts = (1..4).map { Account(status = AccountStatus.ACTIVE).also(em::persist) }
            val hosts = EventOrganizerGroup(name = "Admission hosts").also(em::persist)
            val event = Event(title = "One seat", startsAt = LocalDateTime.now(clock).plusDays(1), capacity = 1,
                createdByUserId = accounts.first().id!!, organizerGroup = hosts, status = EventStatus.OPEN,
                visibilityType = VisibilityType.PUBLIC, joinPolicy = JoinPolicy.INSTANT, kusbfAssociated = false).also(em::persist)
            em.flush()
            accounts.map { it.id!! } to event.id!!
        }!!
        val (accounts, eventId) = ids
        mvc.perform(post("/api/events/$eventId/admission").contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized)
        val views = accounts.map { events.admissionStatus(it, eventId, join) }
        assertThat(views.map { it.status }).containsExactly("ADMITTED", "ADMITTED", "ADMITTED", "WAITING")
        fun joinRequest(account: Long, ticket: String?) = post("/api/events/$eventId/join")
            .header("Authorization", "Bearer ${jwt.generateAccessToken(account)}")
            .apply { if (ticket != null) header(ApplicationAdmissionService.TICKET_HEADER, ticket) }
        mvc.perform(joinRequest(accounts[3], null)).andExpect(status().isTooManyRequests)
        mvc.perform(joinRequest(accounts[0], views[0].ticket)).andExpect(status().isCreated)
        // A replay returns the existing application before the ticket is checked.
        val applied = events.joinEvent(accounts[0], eventId)
        assertThat(events.joinEvent(accounts[0], eventId).id).isEqualTo(applied.id)
        // The room meters throughput only; the event's own capacity still turns the second applicant away.
        assertThrows<IllegalStateException> { events.joinEvent(accounts[1], eventId, views[1].ticket) }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_participants WHERE event_id=?", Long::class.java, eventId)).isEqualTo(1)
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
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{}")).build()
            client.sendAsync(request, java.net.http.HttpResponse.BodyHandlers.ofString())
        }
        val responses = futures.map { it.get(30, TimeUnit.SECONDS) }
        assertThat(responses.map { it.statusCode() }.toSet()).containsExactly(200)
        assertThat(responses.map { it.headers().firstValue("Cache-Control").orElse("") }.toSet()).allMatch { it.contains("no-store") }
        assertThat(responses.map { json.readTree(it.body()).path("data").path("sequence").asLong() }.toSet()).hasSize(1)
        val request = java.net.http.HttpRequest.newBuilder(url).header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json").POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"action\":\"LEAVE\"}")).build()
        val left = client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString())
        assertThat(json.readTree(left.body()).path("data").path("status").asString()).isEqualTo("LEFT")
        client.close()
    }
}
