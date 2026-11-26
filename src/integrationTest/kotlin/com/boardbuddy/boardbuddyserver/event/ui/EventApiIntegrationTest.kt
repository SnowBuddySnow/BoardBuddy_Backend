package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.application.EventConsentService
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentDraftRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantConsentRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.RepeatedTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Release scenarios use the real HTTP/security/service/repository stack and disposable MySQL.
 * No live API, external payment, mail or production database is called. Do not disable Docker
 * requirements or substitute H2 to claim that the locking/concurrency scenarios passed.
 */
@SpringBootTest(properties = ["boardbuddy.event-consent.expiration-scan-ms=86400000"])
@AutoConfigureMockMvc
@Import(EventApiIntegrationTest.ScenarioClockConfiguration::class)
class EventApiIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("event_api")

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            mysql.register(registry)
        }

        @JvmStatic
        @AfterAll
        fun stopDatabase() = mysql.close()
    }

    class ScenarioClock : Clock() {
        private val zoneId = ZoneId.of("Asia/Seoul")
        private val start = Instant.parse("2026-10-09T00:00:00Z")
        @Volatile private var current = start
        override fun getZone(): ZoneId = zoneId
        override fun withZone(zone: ZoneId): Clock = Clock.fixed(current, zone)
        override fun instant(): Instant = current
        fun reset() { current = start }
        fun advance(duration: Duration) { current = current.plus(duration) }
    }

    @TestConfiguration(proxyBeanMethods = false)
    class ScenarioClockConfiguration {
        @Bean
        @Primary
        fun scenarioClock() = ScenarioClock()
    }

    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var json: ObjectMapper
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var groups: EventOrganizerGroupRepository
    @Autowired lateinit var groupMemberships: EventOrganizerGroupMembershipRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var crewMemberships: CrewMembershipRepository
    @Autowired lateinit var participants: EventParticipantRepository
    @Autowired lateinit var answers: EventParticipantConsentRepository
    @Autowired lateinit var drafts: EventParticipantConsentDraftRepository
    @Autowired lateinit var auditLogs: ManagerActionLogRepository
    @Autowired lateinit var consentService: EventConsentService
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var transactions: TransactionTemplate
    @Autowired lateinit var clock: ScenarioClock
    @Autowired lateinit var jdbc: JdbcTemplate

    private lateinit var owner: Account
    private lateinit var member: Account
    private lateinit var other: Account
    private lateinit var group: EventOrganizerGroup

    @BeforeEach
    fun setup() {
        clock.reset()
        // Each test owns different rows. This is not a transactional test: HTTP calls must commit,
        // including a consent-deadline cancellation returned to the client as HTTP 400.
        owner = account()
        member = account()
        other = account()
        group = transactions.execute {
            val crew = crews.saveAndFlush(CoreCrew(name = "Scenario crew ${owner.id}", status = CrewStatus.ACTIVE,
                dailyCapacity = 10, capacityLimited = true, reservationPeriodLimitDays = 7,
                crewPin = "0000", crewPinHash = "synthetic-scenario-only"))
            crewMemberships.saveAndFlush(CrewMembership(account = owner, crew = crew,
                role = CrewRole.CREW_CAPTAIN, status = CrewMembershipStatus.ACTIVE, joinedAt = now()))
            val hosts = groups.saveAndFlush(EventOrganizerGroup(name = "Scenario hosts ${owner.id}"))
            groupMemberships.saveAndFlush(EventOrganizerGroupMembership(eventOrganizerGroup = hosts,
                account = owner, crew = crew, role = EventOrganizerGroupRole.EVENT_GROUP_OWNER))
            hosts
        }!!
    }

    private fun configuration(title: String, window: Int? = 10) = mapOf(
        "event" to mapOf("title" to title, "startsAt" to now().plusDays(1).toString(),
            "capacity" to 3, "organizerGroupId" to group.id, "visibilityType" to "PUBLIC",
            "joinPolicy" to "INSTANT", "kusbfAssociated" to false),
        "consents" to mapOf("consentWindowMinutes" to window, "items" to listOf(mapOf(
            "category" to "OTHER", "title" to "TEST ONLY", "content" to "Synthetic notice",
            "responseType" to "CHECKBOX", "required" to true, "displayOrder" to 0))),
        "refundPolicy" to "Synthetic refund notice"
    )

    @Test
    fun atomicConfigurationCreateCommitsEverySetting() {
        val result = mvc.perform(post("/api/dashboard/events/configurations").header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(configuration("Atomic ${owner.id}"))))
            .andExpect(status().isCreated).andReturn()
        val id = data(result).path("id").asLong()
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_consent_items WHERE event_id = ?", Long::class.java, id)).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT refund_policy FROM events WHERE id = ?", String::class.java, id)).isEqualTo("Synthetic refund notice")
    }

    @Test
    fun pendingProfileTokenCannotBypassSignupThroughDirectEventAdmission() {
        val id = createEvent()
        val pending = accounts.saveAndFlush(Account(status = AccountStatus.PENDING_PROFILE))
        mvc.perform(post("/api/events/{id}/join", id).header("Authorization", bearer(pending)))
            .andExpect(status().isForbidden)
        assertThat(participants.findByEventIdAndAccountId(id, pending.id!!)).isEmpty
    }

    @Test
    fun invalidConsentRollsBackNewEventAndItsSettings() {
        val title = "Atomic rollback ${owner.id}"
        mvc.perform(post("/api/dashboard/events/configurations").header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(configuration(title, null))))
            .andExpect(status().isBadRequest)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM events WHERE title = ?", Long::class.java, title)).isZero()
    }

    @Test
    fun invalidConfigurationUpdateRollsBackTheTitleAndCannotBypassAuthorization() {
        val id = createEvent(open = false)
        val original = jdbc.queryForObject("SELECT title FROM events WHERE id = ?", String::class.java, id)
        val body = json.writeValueAsString(configuration("Must not persist", null))
        mvc.perform(put("/api/dashboard/events/{id}/configuration", id).header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest)
        assertThat(jdbc.queryForObject("SELECT title FROM events WHERE id = ?", String::class.java, id)).isEqualTo(original)
        mvc.perform(put("/api/dashboard/events/{id}/configuration", id).header("Authorization", bearer(other))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(configuration("Forbidden"))))
            .andExpect(status().isForbidden)
    }

    private fun account(admin: Boolean = false): Account = transactions.execute {
        accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = admin))
    }!!

    private fun bearer(account: Account) = "Bearer ${jwt.generateAccessToken(account.id!!)}"
    private fun data(result: MvcResult): JsonNode = json.readTree(result.response.contentAsString).path("data")
    private fun now() = LocalDateTime.now(clock)

    private fun createEvent(policy: String = "INSTANT", capacity: Int = 1, open: Boolean = true): Long {
        val result = mvc.perform(post("/api/dashboard/events").header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf(
                "title" to "Release scenario ${owner.id}", "startsAt" to now().plusDays(1).toString(),
                "capacity" to capacity, "organizerGroupId" to group.id, "visibilityType" to "PUBLIC",
                "joinPolicy" to policy, "kusbfAssociated" to false
            )))).andExpect(status().isCreated).andExpect(jsonPath("$.data.status").value("DRAFT"))
            .andReturn()
        val id = data(result).path("id").asLong()
        if (open) {
            mvc.perform(patch("/api/dashboard/events/{id}", id).header("Authorization", bearer(owner))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"OPEN\"}"))
                .andExpect(status().isOk).andExpect(jsonPath("$.data.status").value("OPEN"))
        }
        return id
    }

    private fun configureConsent(id: Long) {
        mvc.perform(put("/api/dashboard/events/{id}/consents", id).header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf(
                "consentWindowMinutes" to 10,
                "items" to listOf(
                    mapOf("category" to "RISK_ACKNOWLEDGEMENT", "title" to "Scenario acknowledgement",
                        "content" to "Synthetic scenario document.", "responseType" to "CHECKBOX", "required" to true, "displayOrder" to 0),
                    mapOf("category" to "EMERGENCY_CONTACT", "title" to "Scenario contact",
                        "content" to "Synthetic test phone only.", "responseType" to "PHONE", "required" to true, "displayOrder" to 1)
                )
            )))).andExpect(status().isOk)
    }

    private fun configurePayment(id: Long) {
        mvc.perform(put("/api/dashboard/events/{id}/payment-policy", id).header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf(
                "paymentRequired" to true, "participationFee" to 15000, "paymentCurrency" to "KRW",
                "bankName" to "SCENARIO ONLY", "bankAccountNumber" to "000-SCENARIO-NOT-REAL",
                "bankAccountHolder" to "Synthetic fixture", "paymentDeadlineAt" to now().plusHours(12).toString(),
                "refundPolicy" to "Scenario policy, not an actual financial transaction."
            )))).andExpect(status().isOk)
    }

    private fun join(id: Long, who: Account = member): MvcResult = mvc.perform(
        post("/api/events/{id}/join", id).header("Authorization", bearer(who))
    ).andExpect(status().isCreated).andReturn()

    private fun sheet(id: Long, who: Account = member): JsonNode = data(mvc.perform(
        get("/api/events/{id}/consents", id).header("Authorization", bearer(who))
    ).andExpect(status().isOk).andReturn())

    private fun responseCommands(id: Long, who: Account = member): List<Map<String, Any?>> = sheet(id, who)
        .path("items").asSequence().map { item -> mapOf(
            "consentItemId" to item.path("id").asLong(), "documentVersion" to item.path("documentVersion").asInt(),
            "contentHash" to item.path("contentHash").asText(),
            "agreed" to if (item.path("responseType").asText() == "CHECKBOX") true else null,
            "responseText" to if (item.path("responseType").asText() == "PHONE") "010-0000-0000" else null
        ) }.toList()

    private fun submit(id: Long, commands: List<Map<String, Any?>>, expected: Int = 200, who: Account = member): JsonNode {
        val result = mvc.perform(post("/api/events/{id}/consents/responses", id)
            .header("Authorization", bearer(who)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(mapOf("responses" to commands))))
            .andExpect(status().`is`(expected)).andReturn()
        return data(result)
    }

    private fun approve(id: Long, who: Account = member, expected: Int = 200) = mvc.perform(
        patch("/api/dashboard/events/{id}/participants/{userId}", id, who.id)
            .header("Authorization", bearer(owner)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"status\":\"JOINED\"}")
    ).andExpect(status().`is`(expected)).andReturn()

    private fun participant(id: Long, who: Account = member) = participants.findByEventIdAndAccountId(id, who.id!!).orElseThrow()

    @Test
    fun `Korean schedule written by the API keeps identical DATETIME fields in MySQL`() {
        val id = createEvent()
        val stored = jdbc.queryForObject(
            "SELECT DATE_FORMAT(starts_at, '%Y-%m-%dT%H:%i:%s') FROM events WHERE id = ?",
            String::class.java, id
        )
        assertThat(LocalDateTime.parse(stored)).isEqualTo(now().plusDays(1))
    }

    @Test
    fun `existing Korean midnight schedule is returned without a JVM timezone shift`() {
        val id = createEvent()
        jdbc.update("UPDATE events SET application_starts_at = ?, starts_at = ?, ends_at = ? WHERE id = ?",
            "2026-11-05 00:00:00", "2026-11-06 00:00:00", "2026-11-06 02:00:00", id)
        for (path in listOf("/api/events/$id", "/api/dashboard/events/$id")) {
            val event = data(mvc.perform(get(path).header("Authorization", bearer(owner)))
                .andExpect(status().isOk).andReturn())
            assertThat(LocalDateTime.parse(event.path("applicationStartsAt").asText()))
                .isEqualTo(LocalDateTime.of(2026, 11, 5, 0, 0))
            assertThat(LocalDateTime.parse(event.path("startsAt").asText()))
                .isEqualTo(LocalDateTime.of(2026, 11, 6, 0, 0))
            assertThat(LocalDateTime.parse(event.path("endsAt").asText()))
                .isEqualTo(LocalDateTime.of(2026, 11, 6, 2, 0))
        }
    }

    @Test
    fun newAdmissionsCloseExactlyAtStartButExistingApplicationRetriesAreStable() {
        val id = createEvent(capacity = 4)
        val existing = data(join(id)).path("id").asLong()
        clock.advance(Duration.ofDays(1).minusSeconds(1))
        join(id, other) // One second before the Korean start time is still valid.
        clock.advance(Duration.ofSeconds(1))
        val late = account()
        mvc.perform(post("/api/events/{id}/join", id).header("Authorization", bearer(late)))
            .andExpect(status().isBadRequest)
        assertThat(participants.findByEventIdAndAccountId(id, late.id!!)).isEmpty
        assertThat(data(join(id)).path("id").asLong()).isEqualTo(existing)
        clock.advance(Duration.ofDays(2))
        mvc.perform(post("/api/events/{id}/join", id).header("Authorization", bearer(late)))
            .andExpect(status().isBadRequest)
        assertThat(data(join(id)).path("id").asLong()).isEqualTo(existing)
    }

    @Test
    fun ordinaryEditsPreserveConsentIdentityAndEvidenceAndRejectDocumentChanges() {
        val id = createEvent(capacity = 2)
        configureConsent(id)
        join(id)
        submit(id, responseCommands(id))
        fun configuration() = data(mvc.perform(get("/api/dashboard/events/{id}/consents", id)
            .header("Authorization", bearer(owner))).andExpect(status().isOk).andReturn())
        val before = configuration()
        assertThat(before.path("configurationLocked").asBoolean()).isTrue()
        mvc.perform(patch("/api/dashboard/events/{id}", id).header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf(
                "title" to "Ordinary title edit", "startsAt" to now().plusDays(1).toString(),
                "capacity" to 2, "visibilityType" to "PUBLIC", "joinPolicy" to "INSTANT", "kusbfAssociated" to false))))
            .andExpect(status().isOk)
        configureConsent(id) // Exact resubmission must be a no-op, not a destructive replacement.
        assertThat(configuration().path("items")).isEqualTo(before.path("items"))
        val evidence = sheet(id).path("responses")
        val changed = mapOf("consentWindowMinutes" to 10, "items" to listOf(mapOf(
            "category" to "OTHER", "title" to "Changed", "content" to "Changed document",
            "responseType" to "CHECKBOX", "required" to true, "displayOrder" to 0)))
        mvc.perform(put("/api/dashboard/events/{id}/consents", id).header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(changed)))
            .andExpect(status().isBadRequest)
        assertThat(configuration().path("items")).isEqualTo(before.path("items"))
        assertThat(sheet(id).path("responses")).isEqualTo(evidence)
        mvc.perform(post("/api/events/{id}/cancel", id).header("Authorization", bearer(member)))
            .andExpect(status().isOk)
        assertThat(configuration().path("configurationLocked").asBoolean()).isTrue()
        configureConsent(id) // Cancellation does not unlock or replace historical documents.
    }

    @Test
    @DisplayName("EV-A18: sequential configuration repairs the exact partial DRAFT and persists both documents")
    fun partialDraftConfigurationCanBeReconciledWithoutRecreatingEvent() {
        val id = createEvent(open = false)
        fun refund(text: String) = mvc.perform(put("/api/dashboard/events/{id}/refund-policy", id)
            .header("Authorization", bearer(owner)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(mapOf("refundPolicy" to text))))
        refund("TEST ONLY initial partial configuration").andExpect(status().isOk)
        configureConsent(id)
        refund("TEST ONLY repaired configuration").andExpect(status().isOk)
        mvc.perform(get("/api/dashboard/events/{id}/consents", id).header("Authorization", bearer(owner)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.consentWindowMinutes").value(10))
            .andExpect(jsonPath("$.data.items.length()").value(2))
        mvc.perform(get("/api/dashboard/events/{id}/refund-policy", id).header("Authorization", bearer(owner)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.refundPolicy").value("TEST ONLY repaired configuration"))
        mvc.perform(get("/api/dashboard/events/{id}", id).header("Authorization", bearer(owner)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.id").value(id))
            .andExpect(jsonPath("$.data.status").value("DRAFT"))
        assertThat(participants.countCapacityOccupyingByEventId(id)).isZero()
    }

    @RepeatedTest(5)
    @DisplayName("EV-A19: separate concurrent configuration writers succeed or return 409, never 500; explicit reconciliation preserves both")
    fun concurrentConfigurationConflictsAreSafeAndRecoverable() {
        val id = createEvent(open = false)
        val token = bearer(owner)
        val consentBody = json.writeValueAsString(mapOf("consentWindowMinutes" to 10, "items" to listOf(
            mapOf("category" to "OTHER", "title" to "TEST ONLY", "content" to "No legal effect.",
                "responseType" to "CHECKBOX", "required" to true, "displayOrder" to 0))))
        val refundBody = json.writeValueAsString(mapOf("refundPolicy" to "TEST ONLY concurrent notice"))
        val statuses = concurrentStatusRequests(listOf("consents" to consentBody, "refund-policy" to refundBody).map { (suffix, body) -> Callable {
            mvc.perform(put("/api/dashboard/events/{id}/{suffix}", id, suffix)
                .header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().response.status
        } })
        assertThat(statuses).allMatch { it == 200 || it == 409 }.contains(200)
        // Reconciliation is explicit, never an automatic retry of creation or a lost-update override.
        configureConsent(id)
        mvc.perform(put("/api/dashboard/events/{id}/refund-policy", id)
            .header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(refundBody))
            .andExpect(status().isOk)
        mvc.perform(get("/api/dashboard/events/{id}/consents", id).header("Authorization", token))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.items.length()").value(2))
        mvc.perform(get("/api/dashboard/events/{id}/refund-policy", id).header("Authorization", token))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.refundPolicy").value("TEST ONLY concurrent notice"))
    }

    @Test
    @DisplayName("EV-A01: consent, saved draft, payment and retries complete one atomic registration")
    fun instantConsentPaymentJourney() {
        val id = createEvent()
        configureConsent(id)
        configurePayment(id)
        mvc.perform(patch("/api/dashboard/events/{id}/chat-access", id).header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content("{\"chatUrl\":\"https://open.kakao.com/o/scenario\"}"))
            .andExpect(status().isOk)

        mvc.perform(get("/api/events/{id}", id).header("Authorization", bearer(member)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.bankAccountNumber").doesNotExist())
            .andExpect(jsonPath("$.data.chatUrl").doesNotExist())
        val first = data(join(id))
        assertThat(first.path("status").asText()).isEqualTo("CONSENT_PENDING")
        assertThat(participants.countCapacityOccupyingByEventId(id)).isEqualTo(1)
        assertThat(data(join(id)).path("id").asLong()).isEqualTo(first.path("id").asLong())
        for (suffix in listOf("payment-info", "chat-access")) {
            mvc.perform(get("/api/events/{id}/$suffix", id).header("Authorization", bearer(member)))
                .andExpect(status().isForbidden)
        }
        mvc.perform(get("/api/events/{id}/consents", id).header("Authorization", bearer(other)))
            .andExpect(status().isNotFound)

        val commands = responseCommands(id)
        mvc.perform(put("/api/events/{id}/consents/draft", id).header("Authorization", bearer(member))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf("responses" to commands.take(1)))))
            .andExpect(status().isOk)
        assertThat(sheet(id).path("drafts").size()).isEqualTo(1)
        assertThat(submit(id, commands).path("participantStatus").asText()).isEqualTo("JOINED")
        val registered = participant(id)
        assertThat(registered.paymentStatus).isEqualTo(PaymentStatus.UNPAID)
        assertThat(answers.findByParticipantIdOrderByConsentItemDisplayOrderAsc(registered.id!!)).hasSize(2)
        assertThat(drafts.findByParticipantIdOrderByConsentItemDisplayOrderAsc(registered.id!!)).isEmpty()
        submit(id, commands)
        assertThat(answers.findByParticipantIdOrderByConsentItemDisplayOrderAsc(registered.id!!)).hasSize(2)

        mvc.perform(get("/api/events/{id}/payment-info", id).header("Authorization", bearer(member)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.bankAccountNumber").value("000-SCENARIO-NOT-REAL"))
        mvc.perform(get("/api/events/{id}/chat-access", id).header("Authorization", bearer(member)))
            .andExpect(status().isOk)
        mvc.perform(patch("/api/dashboard/events/{id}/participants/{userId}/management", id, member.id)
            .header("Authorization", bearer(owner)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"paymentStatus\":\"PAID\",\"managerMemo\":\"Synthetic reconciliation\"}"))
            .andExpect(status().isOk)
        assertThat(data(join(id)).path("paymentStatus").asText()).isEqualTo("PAID")
        assertThat(participants.findByEventId(id)).hasSize(1)
    }

    @Test
    @DisplayName("EV-A02: malformed final answers roll back the whole sheet, preserving the draft")
    fun malformedAnswerDoesNotPartiallyCommit() {
        val id = createEvent()
        configureConsent(id)
        join(id)
        val commands = responseCommands(id)
        mvc.perform(put("/api/events/{id}/consents/draft", id).header("Authorization", bearer(member))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf("responses" to commands))))
            .andExpect(status().isOk)
        submit(id, listOf(commands[0], commands[1] + ("responseText" to "not-a-phone")), 400)
        val pending = participant(id)
        assertThat(pending.status).isEqualTo(ParticipantStatus.CONSENT_PENDING)
        assertThat(answers.findByParticipantIdOrderByConsentItemDisplayOrderAsc(pending.id!!)).isEmpty()
        assertThat(drafts.findByParticipantIdOrderByConsentItemDisplayOrderAsc(pending.id!!)).hasSize(2)
    }

    @Test
    @DisplayName("EV-A03: stale, duplicate, foreign and refused-required answers never create evidence")
    fun invalidDocumentsDoNotChangeParticipation() {
        val id = createEvent()
        configureConsent(id)
        join(id)
        val commands = responseCommands(id)
        val invalidSheets = listOf(
            listOf(commands[0] + ("contentHash" to "0".repeat(64)), commands[1]),
            listOf(commands[0], commands[0]),
            listOf(commands[0] + ("consentItemId" to Long.MAX_VALUE), commands[1]),
            listOf(commands[0] + ("agreed" to false), commands[1])
        )
        for (invalid in invalidSheets) submit(id, invalid, 400)
        val pending = participant(id)
        assertThat(pending.status).isEqualTo(ParticipantStatus.CONSENT_PENDING)
        assertThat(answers.findByParticipantIdOrderByConsentItemDisplayOrderAsc(pending.id!!)).isEmpty()
    }

    @Test
    @DisplayName("EV-A04: the exact consent deadline cancels durably even though submission returns 400")
    fun expiryCommitsCancellationAndReleasesCapacity() {
        val id = createEvent()
        configureConsent(id)
        join(id)
        val commands = responseCommands(id)
        clock.advance(Duration.ofMinutes(10))
        submit(id, commands, 400)
        val expired = participant(id)
        assertThat(expired.status).isEqualTo(ParticipantStatus.CANCELLED)
        assertThat(expired.cancellationReason).isEqualTo("CONSENT_DEADLINE_EXPIRED")
        assertThat(participants.countCapacityOccupyingByEventId(id)).isZero()
        assertThat(drafts.findByParticipantIdOrderByConsentItemDisplayOrderAsc(expired.id!!)).isEmpty()
        assertThat(data(join(id, other)).path("status").asText()).isEqualTo("CONSENT_PENDING")
    }

    @Test
    @DisplayName("EV-A05: expiration scanning releases an abandoned application's slot")
    fun abandonedApplicationExpiresWithoutAnotherClientRequest() {
        val id = createEvent()
        configureConsent(id)
        join(id)
        clock.advance(Duration.ofMinutes(11))
        consentService.cancelExpiredConsentApplications()
        assertThat(participant(id).status).isEqualTo(ParticipantStatus.CANCELLED)
        assertThat(participants.countCapacityOccupyingByEventId(id)).isZero()
        join(id, other)
    }

    @Test
    @DisplayName("EV-A06: consent then approval then payment never bypasses either registration gate")
    fun approvalJourneyCannotSkipConsent() {
        val id = createEvent(policy = "APPROVAL_REQUIRED")
        configureConsent(id)
        configurePayment(id)
        join(id)
        approve(id, expected = 400)
        assertThat(submit(id, responseCommands(id)).path("participantStatus").asText()).isEqualTo("PENDING")
        mvc.perform(get("/api/events/{id}/payment-info", id).header("Authorization", bearer(member)))
            .andExpect(status().isForbidden)
        approve(id)
        assertThat(participant(id).status).isEqualTo(ParticipantStatus.JOINED)
        assertThat(participant(id).paymentStatus).isEqualTo(PaymentStatus.UNPAID)
        assertThat(participants.countCapacityOccupyingByEventId(id)).isEqualTo(1)
    }

    @Test
    @DisplayName("EV-A07: cancellation hides payment/chat and reapplication reuses one participant row")
    fun cancellationAndReapplicationPreserveIdentity() {
        val id = createEvent()
        configurePayment(id)
        val original = data(join(id)).path("id").asLong()
        mvc.perform(post("/api/events/{id}/cancel", id).header("Authorization", bearer(member)))
            .andExpect(status().isOk)
        assertThat(participants.countCapacityOccupyingByEventId(id)).isZero()
        mvc.perform(get("/api/events/{id}/payment-info", id).header("Authorization", bearer(member)))
            .andExpect(status().isForbidden)
        val rejoined = data(join(id))
        assertThat(rejoined.path("id").asLong()).isEqualTo(original)
        assertThat(participant(id).cancellationReason).isNull()
        assertThat(participants.findByEventId(id)).hasSize(1)
    }

    @Test
    @DisplayName("EV-A08: participant creation freezes payment and consent documents")
    fun configurationCannotChangeUnderAnApplication() {
        val id = createEvent()
        configureConsent(id)
        configurePayment(id)
        join(id)
        mvc.perform(put("/api/dashboard/events/{id}/consents", id).header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content("{\"consentWindowMinutes\":null,\"items\":[]}"))
            .andExpect(status().isBadRequest)
        mvc.perform(put("/api/dashboard/events/{id}/payment-policy", id).header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content("{\"paymentRequired\":false}"))
            .andExpect(status().isBadRequest)
        assertThat(sheet(id).path("items").size()).isEqualTo(2)
    }

    @Test
    @DisplayName("EV-A09: pending approvals do not authorize overbooking the last seat")
    fun approvalCapacityCannotBeExceeded() {
        val id = createEvent(policy = "APPROVAL_REQUIRED")
        join(id)
        join(id, other)
        approve(id)
        approve(id, other, 400)
        assertThat(participant(id, other).status).isEqualTo(ParticipantStatus.PENDING)
        assertThat(participants.countCapacityOccupyingByEventId(id)).isEqualTo(1)
    }

    private fun concurrentStatusRequests(requests: List<Callable<Int>>): List<Int> {
        val ready = CountDownLatch(requests.size)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(requests.size)
        try {
            val futures = requests.map { request -> executor.submit(Callable {
                ready.countDown()
                check(start.await(10, TimeUnit.SECONDS)) { "Scenario start gate timed out" }
                request.call()
            }) }
            check(ready.await(10, TimeUnit.SECONDS)) { "Scenario workers did not become ready" }
            start.countDown()
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            start.countDown()
            executor.shutdownNow()
            check(executor.awaitTermination(10, TimeUnit.SECONDS)) { "Scenario workers did not terminate" }
        }
    }

    @RepeatedTest(5)
    @DisplayName("EV-A10: concurrent applicants cannot both obtain the final seat in MySQL")
    fun concurrentApplicantsCannotOversellLastSeat() {
        val id = createEvent()
        val tokens = listOf(member, other).map(::bearer)
        val statuses = concurrentStatusRequests(tokens.map { token -> Callable {
            mvc.perform(post("/api/events/{id}/join", id).header("Authorization", token))
                .andReturn().response.status
        } })
        assertThat(statuses).containsExactlyInAnyOrder(201, 400)
        assertThat(participants.countCapacityOccupyingByEventId(id)).isEqualTo(1)
    }

    @RepeatedTest(5)
    @DisplayName("EV-A11: concurrent retries from one account create one row, not two registrations")
    fun concurrentRetriesRemainOneParticipation() {
        val id = createEvent(capacity = 2)
        val token = bearer(member)
        val statuses = concurrentStatusRequests(List(2) { Callable {
            mvc.perform(post("/api/events/{id}/join", id).header("Authorization", token))
                .andReturn().response.status
        } })
        assertThat(statuses).containsOnly(201).hasSize(2)
        assertThat(participants.findByEventId(id)).hasSize(1)
        assertThat(participants.countCapacityOccupyingByEventId(id)).isEqualTo(1)
    }

    @Test
    @DisplayName("EV-A12: private answers are masked, unauthorized access is denied, and reveal is audited")
    fun privateAnswersRequireAuthorizedAuditedAccess() {
        val id = createEvent()
        configureConsent(id)
        join(id)
        submit(id, responseCommands(id))
        val endpoint = "/api/dashboard/events/{id}/consent-responses"
        mvc.perform(get(endpoint, id).header("Authorization", bearer(other)))
            .andExpect(status().isForbidden)
        mvc.perform(post("$endpoint/reveal", id).header("Authorization", bearer(other))
            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Scenario privacy check\"}"))
            .andExpect(status().isForbidden)
        mvc.perform(post("$endpoint/export", id).header("Authorization", bearer(other))
            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Scenario privacy check\",\"includeSensitive\":true}"))
            .andExpect(status().isForbidden)

        mvc.perform(get(endpoint, id).header("Authorization", bearer(owner)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.privateValuesRevealed").value(false))
            .andExpect(jsonPath("$.data.participants[0].answers[1].masked").value(true))
            .andExpect(jsonPath("$.data.participants[0].answers[1].responseText").value("•••-••••-0000"))
        mvc.perform(post("$endpoint/reveal", id).header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\"}"))
            .andExpect(status().isBadRequest)
        assertThat(auditLogs.findAllPersonalActivity(owner.id!!)).isEmpty()

        mvc.perform(post("$endpoint/reveal", id).header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Scenario privacy check\"}"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.privateValuesRevealed").value(true))
            .andExpect(jsonPath("$.data.participants[0].answers[1].masked").value(false))
            .andExpect(jsonPath("$.data.participants[0].answers[1].responseText").value("010-0000-0000"))
        val logs = auditLogs.findAllPersonalActivity(owner.id!!)
        assertThat(logs).hasSize(1)
        assertThat(logs.single().actionType).isEqualTo("VIEW_SENSITIVE_CONSENT_RESPONSES")
        assertThat(logs.single().reason).isEqualTo("Scenario privacy check")
    }

    @Test
    @DisplayName("EV-A13: deleting an event cannot erase finalized consent evidence")
    fun finalizedEvidenceSurvivesRejectedDeletionAndClosing() {
        val id = createEvent()
        configureConsent(id)
        join(id)
        submit(id, responseCommands(id))
        mvc.perform(delete("/api/dashboard/events/{id}", id).header("Authorization", bearer(owner)))
            .andExpect(status().isBadRequest)
        mvc.perform(patch("/api/dashboard/events/{id}", id).header("Authorization", bearer(owner))
            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"CLOSED\"}"))
            .andExpect(status().isOk)
        assertThat(answers.findByParticipantIdOrderByConsentItemDisplayOrderAsc(participant(id).id!!)).hasSize(2)
        assertThat(participants.findByEventId(id)).hasSize(1)
    }

    @RepeatedTest(5)
    @DisplayName("EV-A14: concurrent manager approvals cannot both occupy the last seat in MySQL")
    fun concurrentApprovalsCannotOversellLastSeat() {
        val id = createEvent(policy = "APPROVAL_REQUIRED")
        join(id)
        join(id, other)
        val token = bearer(owner)
        val statuses = concurrentStatusRequests(listOf(member, other).map { applicant -> Callable {
            mvc.perform(patch("/api/dashboard/events/{id}/participants/{userId}", id, applicant.id)
                .header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"JOINED\"}"))
                .andReturn().response.status
        } })
        assertThat(statuses).containsExactlyInAnyOrder(200, 400)
        assertThat(participants.countCapacityOccupyingByEventId(id)).isEqualTo(1)
        assertThat(participants.findByEventId(id).count { it.status == ParticipantStatus.PENDING }).isEqualTo(1)
    }

    @RepeatedTest(5)
    @DisplayName("EV-A15: simultaneous final submissions return complete evidence without duplicate rows")
    fun concurrentFinalSubmissionsAreIdempotent() {
        val id = createEvent()
        configureConsent(id)
        join(id)
        val token = bearer(member)
        val body = json.writeValueAsString(mapOf("responses" to responseCommands(id)))
        val statuses = concurrentStatusRequests(List(2) { Callable {
            val result = mvc.perform(post("/api/events/{id}/consents/responses", id)
                .header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk).andReturn()
            assertThat(data(result).path("responses").size()).isEqualTo(2)
            result.response.status
        } })
        assertThat(statuses).containsOnly(200).hasSize(2)
        assertThat(answers.findByParticipantIdOrderByConsentItemDisplayOrderAsc(participant(id).id!!)).hasSize(2)
        assertThat(participants.countCapacityOccupyingByEventId(id)).isEqualTo(1)
    }

    @RepeatedTest(5)
    @DisplayName("EV-A16: cancelling during final submission preserves any committed evidence and its completion time")
    fun cancellationDuringSubmissionDoesNotEraseEvidenceMetadata() {
        cancellationRacePreservesEvidence(manager = false)
    }

    @RepeatedTest(5)
    @DisplayName("EV-A17: manager cancellation during final submission preserves committed consent metadata")
    fun managerCancellationDuringSubmissionDoesNotEraseEvidenceMetadata() {
        cancellationRacePreservesEvidence(manager = true)
    }

    private fun cancellationRacePreservesEvidence(manager: Boolean) {
        val id = createEvent()
        configureConsent(id)
        join(id)
        val token = bearer(member)
        val body = json.writeValueAsString(mapOf("responses" to responseCommands(id)))
        val statuses = concurrentStatusRequests(listOf(
            Callable { mvc.perform(post("/api/events/{id}/consents/responses", id)
                .header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().response.status },
            Callable {
                val request = if (manager) {
                    patch("/api/dashboard/events/{id}/participants/{userId}", id, member.id)
                        .header("Authorization", bearer(owner)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"CANCELLED\"}")
                } else {
                    post("/api/events/{id}/cancel", id).header("Authorization", token)
                }
                mvc.perform(request).andExpect(status().isOk).andReturn().response.status
            }
        ))
        assertThat(statuses[0]).isIn(200, 400)
        val cancelled = participant(id)
        assertThat(cancelled.status).isEqualTo(ParticipantStatus.CANCELLED)
        assertThat(participants.countCapacityOccupyingByEventId(id)).isZero()
        val evidence = answers.findByParticipantIdOrderByConsentItemDisplayOrderAsc(cancelled.id!!)
        if (statuses[0] == 200) {
            assertThat(evidence).hasSize(2)
            assertThat(cancelled.consentCompletedAt).isNotNull()
        } else {
            assertThat(evidence).isEmpty()
        }
    }
}
