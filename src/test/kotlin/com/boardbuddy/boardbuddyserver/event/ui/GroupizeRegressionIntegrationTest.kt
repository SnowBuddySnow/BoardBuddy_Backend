package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import com.boardbuddy.boardbuddyserver.event.application.GroupizeConflictException
import com.boardbuddy.boardbuddyserver.event.application.EventConsentService
import com.boardbuddy.boardbuddyserver.event.application.EventService
import com.boardbuddy.boardbuddyserver.event.application.GroupizeService
import com.boardbuddy.boardbuddyserver.event.domain.*
import com.boardbuddy.boardbuddyserver.event.infrastructure.*
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.*
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.time.LocalDateTime

@SpringBootTest
@AutoConfigureMockMvc
class GroupizeRegressionIntegrationTest {
    @Autowired lateinit var service: GroupizeService
    @Autowired lateinit var eventService: EventService
    @Autowired lateinit var consentService: EventConsentService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var events: EventRepository
    @Autowired lateinit var groups: EventOrganizerGroupRepository
    @Autowired lateinit var participants: EventParticipantRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var allowed: EventAllowedCrewRepository
    @Autowired lateinit var assignments: EventGroupAssignmentRepository
    @Autowired lateinit var documents: EventConsentItemRepository
    @Autowired lateinit var evidence: EventParticipantConsentRepository
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var tx: TransactionTemplate
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var json: ObjectMapper

    @Test
    fun paidChildCancellationRejoinAndConsentCompletionPreserveOneParentCredit() {
        val f = fixture(consent = true)
        val first = f.children[0]
        service.apply(f.host.id!!, f.parent.id!!, f.token, listOf(GroupizeService.Placement(f.user.id!!, first)))
        eventService.cancelParticipation(f.user.id!!, first)
        val rejoined = eventService.joinEvent(f.user.id!!, first)
        assertThat(rejoined.status).isEqualTo(ParticipantStatus.CONSENT_PENDING)
        assertThat(rejoined.paymentStatus).isEqualTo(PaymentStatus.PAID)
        val done = consentService.submitResponses(f.user.id!!, first, responses(first), null, "audit")
        assertThat(done.participant.status).isEqualTo(ParticipantStatus.JOINED)
        assertThat(done.participant.paymentStatus).isEqualTo(PaymentStatus.PAID)
        tx.executeWithoutResult {
            val child = participants.findByEventId(first).single()
            assertThat(child.paymentCreditParticipant!!.id).isEqualTo(f.parentParticipantId)
            assertThat(evidence.findByParticipantIdOrderByConsentItemDisplayOrderAsc(child.id!!)).hasSize(1)
        }
        assertThat(participants.findByEventId(first)).hasSize(1)
    }

    @Test
    fun reassignmentRejectsLateConsentToTheFormerChildAndRequiresFreshConsentForTheNewOne() {
        val f = fixture(consent = true)
        val first = f.children[0]
        val second = f.children[1]
        val firstState = service.apply(f.host.id!!, f.parent.id!!, f.token,
            listOf(GroupizeService.Placement(f.user.id!!, first)))
        val staleResponses = responses(first)
        service.apply(f.host.id!!, f.parent.id!!, firstState.revisionToken,
            listOf(GroupizeService.Placement(f.user.id!!, second)))
        assertThatThrownBy { consentService.submitResponses(f.user.id!!, first, staleResponses, null, "audit") }
            .hasMessageContaining("not awaiting consent")
        assertThat(participants.findByEventId(first).single().status).isEqualTo(ParticipantStatus.CANCELLED)
        assertThat(participants.findByEventId(second).single().status).isEqualTo(ParticipantStatus.CONSENT_PENDING)
        val newChild = participants.findByEventId(second).single()
        assertThat(evidence.findByParticipantIdOrderByConsentItemDisplayOrderAsc(newChild.id!!)).isEmpty()
    }

    @Test
    fun outsiderCannotReadOrMutateTheAllocationOrDiscoverPrivateChildrenThroughFamily() {
        val f = fixture()
        tx.executeWithoutResult { events.findById(f.children[1]).orElseThrow().visibilityType = VisibilityType.INVITE_ONLY }
        val current = service.state(f.host.id!!, f.parent.id!!)
        val outsider = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val auth = "Bearer ${jwt.generateAccessToken(outsider.id)}"
        mvc.perform(get("/api/dashboard/events/${f.parent.id}/groupize").header("Authorization", auth))
            .andExpect(status().isForbidden)
        val bodies = listOf(
            "configuration" to mapOf("revisionToken" to current.revisionToken, "maximumApplicants" to 4),
            "children" to mapOf("revisionToken" to current.revisionToken, "children" to listOf(mapOf("capacity" to 1))),
            "preview" to mapOf("revisionToken" to current.revisionToken, "placements" to emptyList<Any>(), "randomize" to false),
            "assignments" to mapOf("revisionToken" to current.revisionToken, "placements" to emptyList<Any>())
        )
        bodies.forEach { (operation, body) ->
            val url = "/api/dashboard/events/${f.parent.id}/groupize/$operation"
            val request = if (operation in listOf("configuration", "assignments")) put(url) else post(url)
            mvc.perform(request.header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(body))).andExpect(status().isForbidden)
        }
        mvc.perform(get("/api/events/${f.parent.id}/family").header("Authorization", auth))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.children.length()").value(1))
            .andExpect(jsonPath("$.data.children[0].id").value(f.children[0]))
        mvc.perform(get("/api/events/${f.children[1]}").header("Authorization", auth))
            .andExpect(status().isNotFound)
        assertThat(service.state(f.host.id!!, f.parent.id!!).revisionToken).isEqualTo(current.revisionToken)
        assertThat(assignments.findByParentEventIdOrderByAccountIdAsc(f.parent.id!!)).isEmpty()
    }

    @Test
    fun reversingAParentPaymentMustNotLeaveAnActiveChildWithAnUnfundedPaidCredit() {
        val f = fixture()
        service.apply(f.host.id!!, f.parent.id!!, f.token,
            listOf(GroupizeService.Placement(f.user.id!!, f.children[0])))
        val updated = eventService.updateParticipantManagementDetails(f.host.id!!,
            f.parent.id!!, f.user.id!!, PaymentStatus.UNPAID, "Payment correction")
        assertThat(updated.paymentStatus).isEqualTo(PaymentStatus.UNPAID)
        tx.executeWithoutResult {
            val child = participants.findByEventId(f.children[0]).single()
            assertThat(child.paymentCreditParticipant!!.paymentStatus).isEqualTo(PaymentStatus.UNPAID)
            assertThat(child.paymentStatus).isEqualTo(PaymentStatus.UNPAID)
        }
        val current = service.state(f.host.id!!, f.parent.id!!)
        eventService.updateParticipantManagementDetails(f.host.id!!, f.parent.id!!, f.user.id!!, PaymentStatus.PAID, null)
        assertThat(participants.findByEventId(f.children[0]).single().paymentStatus).isEqualTo(PaymentStatus.PAID)
        assertThatThrownBy { service.apply(f.host.id!!, f.parent.id!!, current.revisionToken,
            listOf(GroupizeService.Placement(f.user.id!!, f.children[1]))) }.isInstanceOf(GroupizeConflictException::class.java)
        eventService.updateParticipantManagementDetails(f.host.id!!, f.parent.id!!, f.user.id!!, null, null)
        assertThat(participants.findByEventId(f.children[0]).single().paymentStatus).isEqualTo(PaymentStatus.UNPAID)
    }

    @Test
    fun manualChildPaymentCorrectionsAreIndependentAndMemoOnlyEditsRetainCredit() {
        val f = fixture()
        service.apply(f.host.id!!, f.parent.id!!, f.token,
            listOf(GroupizeService.Placement(f.user.id!!, f.children[0])))
        eventService.updateParticipantManagementDetails(f.host.id!!, f.children[0], f.user.id!!, PaymentStatus.PAID, "Memo only")
        tx.executeWithoutResult {
            assertThat(participants.findByEventId(f.children[0]).single().paymentCreditParticipant!!.id)
                .isEqualTo(f.parentParticipantId)
        }
        eventService.updateParticipantManagementDetails(f.host.id!!, f.parent.id!!, f.user.id!!, PaymentStatus.UNPAID, null)
        eventService.updateParticipantManagementDetails(f.host.id!!, f.children[0], f.user.id!!, PaymentStatus.PAID, "Independent receipt")
        eventService.updateParticipantManagementDetails(f.host.id!!, f.parent.id!!, f.user.id!!, PaymentStatus.PAID, null)
        eventService.updateParticipantManagementDetails(f.host.id!!, f.parent.id!!, f.user.id!!, PaymentStatus.UNPAID, null)
        tx.executeWithoutResult {
            val child = participants.findByEventId(f.children[0]).single()
            assertThat(child.paymentStatus).isEqualTo(PaymentStatus.PAID)
            assertThat(child.paymentCreditParticipant).isNull()
        }
        val current = service.state(f.host.id!!, f.parent.id!!)
        assertThatThrownBy { service.apply(f.host.id!!, f.parent.id!!, current.revisionToken,
            listOf(GroupizeService.Placement(f.user.id!!, f.children[1]))) }.hasMessageContaining("reconciled")
    }

    @Test
    fun paymentCorrectionAndReassignmentSerializeWithoutUnfundedCredits() {
        val f = fixture()
        val state = service.apply(f.host.id!!, f.parent.id!!, f.token,
            listOf(GroupizeService.Placement(f.user.id!!, f.children[0])))
        val start = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val correction = executor.submit(Callable {
                start.await(5, TimeUnit.SECONDS)
                eventService.updateParticipantManagementDetails(f.host.id!!, f.parent.id!!, f.user.id!!, PaymentStatus.UNPAID, null)
            })
            val allocation = executor.submit(Callable {
                start.await(5, TimeUnit.SECONDS)
                runCatching { service.apply(f.host.id!!, f.parent.id!!, state.revisionToken,
                    listOf(GroupizeService.Placement(f.user.id!!, f.children[1]))) }
            })
            start.countDown()
            correction.get(20, TimeUnit.SECONDS)
            val result = allocation.get(20, TimeUnit.SECONDS)
            if (result.isFailure) assertThat(result.exceptionOrNull()).isInstanceOf(GroupizeConflictException::class.java)
        }
        tx.executeWithoutResult {
            f.children.flatMap { participants.findByEventId(it) }.forEach { child ->
                assertThat(child.paymentStatus).isEqualTo(PaymentStatus.UNPAID)
                child.paymentCreditParticipant?.let { assertThat(it.paymentStatus).isEqualTo(PaymentStatus.UNPAID) }
            }
        }
    }

    @Test
    fun randomizerFindsTheFeasiblePlanAcrossAsymmetricCrewRestrictionsForEverySeed() {
        val f = fixture()
        val other = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        participants.saveAndFlush(EventParticipant(event = f.parent, account = other, status = ParticipantStatus.JOINED,
            joinedAt = LocalDateTime.now()))
        val users = listOf(f.user, other)
        val memberCrews = users.mapIndexed { index, user ->
            val crew = crews.saveAndFlush(CoreCrew(name = "Restriction ${f.parent.id}-$index", status = CrewStatus.ACTIVE,
                dailyCapacity = 1, capacityLimited = false, reservationPeriodLimitDays = 0,
                crewPin = "1234", crewPinHash = "test-hash"))
            memberships.saveAndFlush(CrewMembership(account = user, crew = crew, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))
            crew
        }
        tx.executeWithoutResult {
            f.children.forEachIndexed { index, childId ->
                val child = events.findById(childId).orElseThrow()
                child.visibilityType = VisibilityType.CREW_LIMITED
                memberCrews.filterIndexed { crewIndex, _ -> index == 0 || crewIndex == 1 }.forEach {
                    allowed.save(EventAllowedCrew(event = child, crew = it))
                }
            }
        }
        val current = service.state(f.host.id!!, f.parent.id!!)
        for (seed in 1L..50L) {
            val plan = service.preview(f.host.id!!, f.parent.id!!, current.revisionToken, emptyList(), true, seed)
            assertThat(plan.unassignedUserIds).isEmpty()
            assertThat(plan.placements.associate { it.userId to it.childEventId })
                .isEqualTo(mapOf(f.user.id!! to f.children[0], other.id!! to f.children[1]))
        }
    }

    @Test
    fun randomizerDoesNotPlaceAMemberBackIntoAChildThatRemovedThem() {
        val f = fixture()
        tx.executeWithoutResult {
            participants.save(EventParticipant(event = events.findById(f.children[0]).orElseThrow(), account = f.user,
                status = ParticipantStatus.REMOVED, paymentStatus = PaymentStatus.UNPAID, joinedAt = LocalDateTime.now()))
        }
        val current = service.state(f.host.id!!, f.parent.id!!)
        val plan = service.preview(f.host.id!!, f.parent.id!!, current.revisionToken, emptyList(), true, 1)
        assertThat(plan.placements.single().childEventId).isEqualTo(f.children[1])
        service.apply(f.host.id!!, f.parent.id!!, plan.revisionToken, plan.placements)
        assertThat(participants.findByEventId(f.children[0]).single().status).isEqualTo(ParticipantStatus.REMOVED)
    }

    @Test
    fun parentCancellationPreservesConcurrentChildConsent() = assertParentActionPreservesChildConsent(manager = false)

    @Test
    fun parentRemovalPreservesConcurrentChildConsent() = assertParentActionPreservesChildConsent(manager = true)

    private fun assertParentActionPreservesChildConsent(manager: Boolean) {
        val f = fixture(consent = true)
        val childId = f.children.first()
        val userId = f.user.id!!
        val parentId = f.parent.id!!
        service.apply(f.host.id!!, parentId, f.token, listOf(GroupizeService.Placement(userId, childId)))
        val childParticipantId = participants.findByEventId(childId).single().id!!
        val answerCommands = responses(childId)
        Executors.newSingleThreadExecutor().use { executor ->
            lateinit var parentAction: Future<*>
            val completedAt = tx.execute {
                // Hold the same row lock that a consent submission holds while it writes its evidence.
                jdbc.queryForObject("SELECT id FROM event_participants WHERE id = ? FOR UPDATE",
                    Long::class.java, childParticipantId)
                parentAction = executor.submit {
                    if (manager) {
                        eventService.updateParticipantStatus(f.host.id!!, parentId, userId, ParticipantStatus.REMOVED)
                    } else {
                        eventService.cancelParticipation(userId, parentId)
                    }
                }
                awaitParentActionAtChildRow(parentAction)
                consentService.submitResponses(userId, childId, answerCommands, null, "test")
                    .participant.consentCompletedAt
            }
            assertThat(completedAt).isNotNull()
            parentAction.get(15, TimeUnit.SECONDS)
        }
        val child = participants.findByEventId(childId).single()
        assertThat(child.status).isEqualTo(if (manager) ParticipantStatus.REMOVED else ParticipantStatus.CANCELLED)
        assertThat(child.consentCompletedAt).isNotNull()
        assertThat(evidence.findByParticipantIdOrderByConsentItemDisplayOrderAsc(childParticipantId)).hasSize(1)
    }

    private fun awaitParentActionAtChildRow(parentAction: Future<*>) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        while (System.nanoTime() < deadline && !parentAction.isDone) {
            // MySQL exposes statements from other connections of the same test user.
            val statements = jdbc.query("SHOW FULL PROCESSLIST") { row, _ -> row.getString("Info") }
            if (statements.filterNotNull().any { statement ->
                    val sql = statement.lowercase()
                    sql.startsWith("update event_participants ") ||
                        (sql.contains("event_participants") && sql.contains("parent_event_id") && sql.contains("for update"))
                }) {
                return
            }
            Thread.sleep(10)
        }
        error("Parent action did not reach the locked child row")
    }

    @Test
    fun restoringRemovedApplicantCannotOverfillGroupizePool() {
        val f = fixture()
        val parentId = f.parent.id!!
        val hostId = f.host.id!!
        val removedId = f.user.id!!
        eventService.updateParticipantStatus(hostId, parentId, removedId, ParticipantStatus.REMOVED)
        tx.executeWithoutResult { events.findById(parentId).orElseThrow().joinPolicy = JoinPolicy.APPROVAL_REQUIRED }
        service.configure(hostId, parentId, 1)
        val other = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        assertThat(eventService.joinEvent(other.id!!, parentId).status).isEqualTo(ParticipantStatus.PENDING)

        mvc.perform(patch("/api/dashboard/events/{id}/participants/{userId}", parentId, removedId)
            .header("Authorization", "Bearer ${jwt.generateAccessToken(hostId)}")
            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"PENDING\"}"))
            .andExpect(status().isBadRequest)

        assertThat(participants.findByEventIdAndAccountId(parentId, removedId).orElseThrow().status)
            .isEqualTo(ParticipantStatus.REMOVED)
        assertThat(eventService.updateParticipantStatus(hostId, parentId, other.id!!, ParticipantStatus.JOINED).status)
            .isEqualTo(ParticipantStatus.JOINED)
        assertThat(participants.countByEventIdAndStatusIn(parentId, GroupizeService.ACTIVE_POOL)).isEqualTo(1)
    }

    private fun responses(eventId: Long) = documents.findByEventIdOrderByDisplayOrderAscIdAsc(eventId).map {
        EventConsentService.ConsentResponseCommand(it.id, it.documentVersion, it.contentHash, true, null)
    }

    private fun fixture(consent: Boolean = false): Fixture {
        val host = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = true))
        val user = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val group = groups.saveAndFlush(EventOrganizerGroup(name = "Extra audit host"))
        val parent = events.saveAndFlush(Event(title = "Extra audit parent", startsAt = LocalDateTime.now().plusDays(10),
            capacity = 2, status = EventStatus.OPEN, kusbfAssociated = false, visibilityType = VisibilityType.PUBLIC,
            joinPolicy = JoinPolicy.INSTANT, createdByUserId = host.id!!, organizerGroup = group))
        tx.executeWithoutResult {
            val stored = events.findById(parent.id!!).orElseThrow()
            stored.updatePaymentPolicy(true, BigDecimal("10000"), "KRW", "Bank", "123", "Host", null, "Pay", "Refund")
            if (consent) {
                stored.consentWindowMinutes = 30
                documents.save(EventConsentItem(event = stored, category = ConsentCategory.OTHER, title = "Audit rules",
                    content = "Synthetic audit consent", contentHash = "a".repeat(64),
                    responseType = ConsentResponseType.CHECKBOX, required = true, displayOrder = 0,
                    documentVersion = 1, createdBy = host))
            }
        }
        val participant = participants.saveAndFlush(EventParticipant(event = parent, account = user,
            status = ParticipantStatus.JOINED, joinedAt = LocalDateTime.now(), paymentStatus = PaymentStatus.PAID))
        val configured = service.configure(host.id!!, parent.id!!, 2)
        val state = service.createChildren(host.id!!, parent.id!!, configured.revisionToken,
            List(2) { GroupizeService.ChildCommand(capacity = 1) })
        return Fixture(host, user, parent, participant.id!!, state.children.map { it.id }, state.revisionToken)
    }

    private data class Fixture(val host: Account, val user: Account, val parent: Event,
        val parentParticipantId: Long, val children: List<Long>, val token: String)
    companion object {
        private val mysql = IntegrationMySql("groupize_regressions")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
        @JvmStatic @AfterAll fun closeDatabase() = mysql.close()
    }
}
