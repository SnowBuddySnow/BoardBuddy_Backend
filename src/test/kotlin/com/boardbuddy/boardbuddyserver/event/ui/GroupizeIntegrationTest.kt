package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolRepository
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.event.application.GroupizeConflictException
import com.boardbuddy.boardbuddyserver.event.application.GroupizeService
import com.boardbuddy.boardbuddyserver.event.application.EventService
import com.boardbuddy.boardbuddyserver.event.domain.*
import com.boardbuddy.boardbuddyserver.event.infrastructure.*
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.*
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.math.BigDecimal
import java.time.LocalDateTime
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.reflect.full.memberProperties

@Import(GroupizeIntegrationTest.PreciseClockConfiguration::class)
@SpringBootTest
@AutoConfigureMockMvc
class GroupizeIntegrationTest {
    @Autowired lateinit var service: GroupizeService
    @Autowired lateinit var eventService: EventService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var events: EventRepository
    @Autowired lateinit var groups: EventOrganizerGroupRepository
    @Autowired lateinit var participants: EventParticipantRepository
    @Autowired lateinit var assignments: EventGroupAssignmentRepository
    @Autowired lateinit var consents: EventConsentItemRepository
    @Autowired lateinit var evidence: EventParticipantConsentRepository
    @Autowired lateinit var contacts: EventContactRepository
    @Autowired lateinit var tx: TransactionTemplate
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var json: ObjectMapper
    @Autowired lateinit var schools: SchoolRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var allowedCrews: EventAllowedCrewRepository

    @ParameterizedTest @EnumSource(EventPlanningMode::class)
    fun subeventsSnapshotAllWrittenPropertiesWithNewIdsAndSeparateConsentDefinitions(mode: EventPlanningMode) {
        val f = fixture(mode = mode)
        tx.executeWithoutResult {
            val parent = events.findById(f.parent.id!!).orElseThrow()
            parent.description = "All written details"; parent.activityType = "BOARD_GAME"
            parent.applicationStartsAt = LocalDateTime.now().minusDays(1)
            parent.endsAt = parent.startsAt.plusHours(2); parent.locationName = "Hall"; parent.locationAddress = "Seoul"
            parent.chatUrl = "https://example.test/chat"; parent.chatPasscode = "room"; parent.chatInstructions = "Join us"
            parent.crewMemberLimit = 3; parent.consentWindowMinutes = 45
            parent.updatePaymentPolicy(true, BigDecimal("15000"), "KRW", "Bank", "1234", "Holder",
                parent.startsAt.minusDays(1), "Payment instructions", "Refund instructions")
            consents.save(EventConsentItem(event = parent, category = ConsentCategory.OTHER, title = "Rules",
                content = "Read rules", contentHash = "a".repeat(64), responseType = ConsentResponseType.CHECKBOX,
                required = true, displayOrder = 0, documentVersion = 4, createdBy = f.host))
            contacts.save(EventContact(event = parent, type = EventContactType.KAKAO_OPEN_CHAT, value = "https://example.test/contact", note = "Contact"))
        }
        val result = children(f, 2)
        tx.executeWithoutResult {
            val parent = events.findById(f.parent.id!!).orElseThrow()
            val child = events.findById(result.children.first().id).orElseThrow()
            val names = listOf("title", "description", "activityType", "planningMode", "applicationStartsAt", "startsAt", "endsAt",
                "locationName", "locationAddress", "chatUrl", "chatPasscode", "chatInstructions", "capacity", "capacityLimited",
                "crewMemberLimit", "consentWindowMinutes", "paymentRequired", "participationFee", "paymentCurrency", "bankName",
                "bankAccountNumber", "bankAccountHolder", "paymentDeadlineAt", "paymentInstructions", "refundPolicy", "kusbfAssociated",
                "visibilityType", "joinPolicy")
            Event::class.memberProperties.filter { it.name in names }.forEach { property ->
                assertThat(property.get(child)).describedAs(property.name).isEqualTo(property.get(parent))
            }
            assertThat(child.id).isNotEqualTo(parent.id)
            assertThat(child.publicCode).isNotEqualTo(parent.publicCode)
            assertThat(child.parentEvent!!.id).isEqualTo(parent.id)
            val definition = consents.findByEventIdOrderByDisplayOrderAscIdAsc(child.id!!).single()
            val original = consents.findByEventIdOrderByDisplayOrderAscIdAsc(parent.id!!).single()
            assertThat(definition.id).isNotEqualTo(original.id)
            assertThat(definition.contentHash).isEqualTo(original.contentHash)
            assertThat(definition.documentVersion).isEqualTo(1)
            assertThat(contacts.findByEvent(child).orElseThrow().value).isEqualTo("https://example.test/contact")
            assertThat(participants.findByEventId(child.id!!)).isEmpty()
            parent.description = "Changed later"
            assertThat(child.description).isEqualTo("All written details")
        }
        assertThatThrownBy { service.configure(f.host.id!!, result.children.first().id, null) }.hasMessageContaining("Nested")
    }

    @ParameterizedTest @EnumSource(EventPlanningMode::class)
    fun manualAssignmentsAreAtomicRetryableAndAppearInOrdinaryEventApis(mode: EventPlanningMode) {
        val f = fixture(applicants = 4, mode = mode)
        val current = children(f, 2, 2)
        val plan = listOf(GroupizeService.Placement(f.users[0].id!!, current.children[0].id, true),
            GroupizeService.Placement(f.users[1].id!!, current.children[1].id))
        val preview = service.preview(f.host.id!!, f.parent.id!!, current.revisionToken, plan, false, null)
        assertThat(preview.unassignedUserIds).hasSize(2)
        assertThat(assignments.findByParentEventIdOrderByAccountIdAsc(f.parent.id!!)).isEmpty()
        service.apply(f.host.id!!, f.parent.id!!, preview.revisionToken, preview.placements)
        service.apply(f.host.id!!, f.parent.id!!, preview.revisionToken, preview.placements)
        assertThat(participants.findByEventId(current.children[0].id)).hasSize(1)
        assertThat(participants.findByEventId(f.parent.id!!)).hasSize(4)
        mvc.perform(get("/api/events/${current.children[0].id}").header("Authorization", bearer(f.users[0])))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.parentEventId").value(f.parent.id))
        mvc.perform(get("/api/events/${f.parent.id}/family").header("Authorization", bearer(f.users[0])))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.children.length()").value(2))
        assertThatThrownBy { eventService.joinEvent(f.users[2].id!!, current.children[0].id) }.hasMessageContaining("assignment")
        eventService.cancelParticipation(f.users[0].id!!, f.parent.id!!)
        assertThat(participants.findByEventId(current.children[0].id).single().status).isEqualTo(ParticipantStatus.CANCELLED)
    }

    @Test
    fun randomizerBalancesUnevenPoolsPreservesLockedPlacementsAndRejectsInsufficientCapacity() {
        val f = fixture(applicants = 5)
        val current = children(f, 2, 3)
        val fixed = GroupizeService.Placement(f.users[0].id!!, current.children[0].id, true)
        val plan = service.preview(f.host.id!!, f.parent.id!!, current.revisionToken, listOf(fixed), true, 42)
        assertThat(plan.placements).contains(fixed)
        assertThat(plan.placements.map { it.userId }.toSet()).hasSize(5)
        assertThat(plan.placements.groupingBy { it.childEventId }.eachCount().values).containsExactlyInAnyOrder(2, 3)
        assertThat(service.preview(f.host.id!!, f.parent.id!!, current.revisionToken, listOf(fixed), true, 42)).isEqualTo(plan)
        val small = fixture(applicants = 3)
        val limited = children(small, 2, 1)
        assertThatThrownBy { service.preview(small.host.id!!, small.parent.id!!, limited.revisionToken, emptyList(), true, 1) }
            .hasMessageContaining("enough capacity")
    }

    @Test
    fun stalePoolsDuplicatePlacementForeignChildrenAndUnauthorizedHostsAreRejected() {
        val f = fixture(applicants = 2)
        val current = children(f, 2, 2)
        val first = GroupizeService.Placement(f.users[0].id!!, current.children[0].id)
        assertThatThrownBy { service.preview(f.host.id!!, f.parent.id!!, current.revisionToken,
            listOf(first, first.copy(childEventId = current.children[1].id)), false, null) }.hasMessageContaining("only one")
        assertThatThrownBy { service.preview(f.host.id!!, f.parent.id!!, current.revisionToken,
            listOf(first.copy(childEventId = f.parent.id!!)), false, null) }.hasMessageContaining("does not belong")
        mvc.perform(get("/api/dashboard/events/${f.parent.id}/groupize").header("Authorization", bearer(f.users[0])))
            .andExpect(status().isForbidden)
        eventService.cancelParticipation(f.users[1].id!!, f.parent.id!!)
        mvc.perform(put("/api/dashboard/events/${f.parent.id}/groupize/assignments").header("Authorization", bearer(f.host))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(mapOf("revisionToken" to current.revisionToken, "placements" to listOf(first)))))
            .andExpect(status().isConflict)
        assertThat(assignments.findByParentEventIdOrderByAccountIdAsc(f.parent.id!!)).isEmpty()
    }

    @Test
    fun concurrentHostPlansCannotOverwriteEachOther() {
        val f = fixture(applicants = 1)
        val current = children(f, 2, 2)
        val start = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val futures = current.children.map { child -> executor.submit(Callable {
                start.await(5, TimeUnit.SECONDS)
                runCatching { service.apply(f.host.id!!, f.parent.id!!, current.revisionToken,
                    listOf(GroupizeService.Placement(f.users[0].id!!, child.id))) }
            }) }
            start.countDown()
            val results = futures.map { it.get(20, TimeUnit.SECONDS) }
            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(results.single { it.isFailure }.exceptionOrNull()).isInstanceOf(GroupizeConflictException::class.java)
        }
    }

    @Test
    fun optionalMaximumCountsPendingApplicantsAndUnlimitedDoesNotUseANumericSentinel() {
        val f = fixture(applicants = 2)
        tx.executeWithoutResult { participants.findByEventId(f.parent.id!!).first().status = ParticipantStatus.PENDING }
        val limited = service.configure(f.host.id!!, f.parent.id!!, 2)
        val next = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        assertThatThrownBy { eventService.joinEvent(next.id!!, f.parent.id!!) }.hasMessageContaining("capacity")
        service.configure(f.host.id!!, f.parent.id!!, null, limited.revisionToken)
        assertThat(eventService.joinEvent(next.id!!, f.parent.id!!).status).isEqualTo(ParticipantStatus.JOINED)
    }

    @Test
    fun childConsentIsFreshAndParentPaymentIsCreditedWithoutDuplicatingACharge() {
        val f = fixture(applicants = 1)
        tx.executeWithoutResult {
            val parent = events.findById(f.parent.id!!).orElseThrow()
            parent.updatePaymentPolicy(true, BigDecimal("10000"), "KRW", "Bank", "123", "Host", null, "Pay", "Refund")
            parent.consentWindowMinutes = 30
            consents.save(EventConsentItem(event = parent, category = ConsentCategory.OTHER, title = "Agree", content = "Rules",
                contentHash = "a".repeat(64), responseType = ConsentResponseType.CHECKBOX, required = true, displayOrder = 0,
                documentVersion = 2, createdBy = f.host))
            val applicant = participants.findByEventId(parent.id!!).single()
            applicant.paymentStatus = PaymentStatus.PAID
        }
        val current = children(f, 2, 2)
        val selected = listOf(GroupizeService.Placement(f.users[0].id!!, current.children[0].id))
        val applied = service.apply(f.host.id!!, f.parent.id!!, current.revisionToken, selected)
        tx.executeWithoutResult {
            val child = participants.findByEventId(current.children[0].id).single()
            assertThat(child.status).isEqualTo(ParticipantStatus.CONSENT_PENDING)
            assertThat(child.consentCompletedAt).isNull()
            assertThat(child.paymentStatus).isEqualTo(PaymentStatus.PAID)
            assertThat(child.paymentCreditParticipant!!.event.id).isEqualTo(f.parent.id)
        }
        service.apply(f.host.id!!, f.parent.id!!, applied.revisionToken,
            listOf(GroupizeService.Placement(f.users[0].id!!, current.children[1].id)))
        assertThat(participants.findByEventId(current.children[0].id).single().status).isEqualTo(ParticipantStatus.CANCELLED)
        assertThat(participants.findByEventId(current.children[1].id).single().paymentStatus).isEqualTo(PaymentStatus.PAID)
    }

    @Test
    fun childAdmissionResponsesFollowAssignmentsAndPreserveSelfCancelledRejoining() {
        val f = fixture(applicants = 1)
        val user = f.users.single()
        var state = children(f, 2, 2)
        val first = state.children[0].id
        val second = state.children[1].id
        fun admission(eventId: Long, expected: Boolean, participantStatus: ParticipantStatus? = null) {
            val result = mvc.perform(get("/api/events/$eventId").header("Authorization", bearer(user)))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.data.groupizeAdmissionAllowed").value(expected))
            if (participantStatus != null) result.andExpect(jsonPath("$.data.currentUserStatus").value(participantStatus.name))
        }

        mvc.perform(get("/api/events/${f.parent.id}").header("Authorization", bearer(user)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.groupizeAdmissionAllowed").doesNotExist())
        admission(first, false)
        admission(second, false)
        state = service.apply(f.host.id!!, f.parent.id!!, state.revisionToken,
            listOf(GroupizeService.Placement(user.id!!, first)))
        admission(first, true, ParticipantStatus.JOINED)
        admission(second, false)

        service.apply(f.host.id!!, f.parent.id!!, state.revisionToken,
            listOf(GroupizeService.Placement(user.id!!, second)))
        admission(first, false, ParticipantStatus.CANCELLED)
        admission(second, true, ParticipantStatus.JOINED)
        mvc.perform(post("/api/events/$first/join").header("Authorization", bearer(user)))
            .andExpect(status().isForbidden)

        mvc.perform(post("/api/events/$second/cancel").header("Authorization", bearer(user)))
            .andExpect(status().isOk)
        admission(second, true, ParticipantStatus.CANCELLED)
        mvc.perform(post("/api/events/$second/join").header("Authorization", bearer(user)))
            .andExpect(status().isCreated).andExpect(jsonPath("$.data.status").value("JOINED"))
        admission(second, true, ParticipantStatus.JOINED)

        eventService.cancelParticipation(user.id!!, f.parent.id!!)
        admission(second, false, ParticipantStatus.CANCELLED)
        mvc.perform(post("/api/events/$second/join").header("Authorization", bearer(user)))
            .andExpect(status().isForbidden)
    }

    @Test
    fun removedAssignmentsCannotBeUsedToRejoinAChildAndPaidChildrenRequireReconciliation() {
        val f = fixture(applicants = 1)
        var state = children(f, 2, 2)
        state = service.apply(f.host.id!!, f.parent.id!!, state.revisionToken,
            listOf(GroupizeService.Placement(f.users[0].id!!, state.children[0].id)))
        tx.executeWithoutResult {
            participants.findByEventId(state.children[0].id).single().paymentStatus = PaymentStatus.PAID
        }
        val paid = service.state(f.host.id!!, f.parent.id!!)
        assertThatThrownBy { service.apply(f.host.id!!, f.parent.id!!, paid.revisionToken, emptyList()) }
            .hasMessageContaining("reconciled")
        assertThat(participants.findByEventId(state.children[0].id).single().status).isEqualTo(ParticipantStatus.JOINED)
        tx.executeWithoutResult { participants.findByEventId(state.children[0].id).single().paymentStatus = PaymentStatus.UNPAID }
        val unpaid = service.state(f.host.id!!, f.parent.id!!)
        service.apply(f.host.id!!, f.parent.id!!, unpaid.revisionToken, emptyList())
        assertThatThrownBy { eventService.joinEvent(f.users[0].id!!, state.children[0].id) }.hasMessageContaining("assignment")
    }

    @Test
    fun crewRestrictionsAreCopiedAndRandomizationRespectsPerCrewLimits() {
        val f = fixture(applicants = 4)
        val school = schools.saveAndFlush(School(name = "Crew school ${f.parent.id}"))
        val allowed = List(2) { index -> crews.saveAndFlush(CoreCrew(name = "Crew $index", affiliatedSchool = school,
            status = CrewStatus.ACTIVE, dailyCapacity = 1, capacityLimited = false, reservationPeriodLimitDays = 0,
            crewPin = "1234", crewPinHash = "test-hash")) }
        f.users.forEachIndexed { index, account -> memberships.saveAndFlush(CrewMembership(account = account,
            crew = allowed[index / 2], role = CrewRole.CREW_MEMBER, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now())) }
        tx.executeWithoutResult {
            val parent = events.findById(f.parent.id!!).orElseThrow()
            parent.visibilityType = VisibilityType.CREW_LIMITED; parent.crewMemberLimit = 1; parent.kusbfAssociated = true
            allowed.forEach { allowedCrews.save(EventAllowedCrew(event = parent, crew = it)) }
        }
        val current = children(f, 2, 2)
        current.children.forEach { assertThat(allowedCrews.findByEventId(it.id)).hasSize(2) }
        val preview = service.preview(f.host.id!!, f.parent.id!!, current.revisionToken, emptyList(), true, 55)
        val crewByUser = f.users.mapIndexed { index, account -> account.id!! to index / 2 }.toMap()
        preview.placements.groupBy { it.childEventId }.values.forEach { group ->
            assertThat(group.map { crewByUser[it.userId] }).containsExactlyInAnyOrder(0, 1)
        }
    }

    private fun children(f: Fixture, count: Int, capacity: Int? = null): GroupizeService.State {
        val configured = service.configure(f.host.id!!, f.parent.id!!, null)
        return service.createChildren(f.host.id!!, f.parent.id!!, configured.revisionToken,
            List(count) { GroupizeService.ChildCommand(capacity = capacity) })
    }

    private fun fixture(applicants: Int = 0, mode: EventPlanningMode = EventPlanningMode.MANAGER_PLANNED): Fixture {
        val host = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = true))
        val group = groups.saveAndFlush(EventOrganizerGroup(name = "Groupize host"))
        val parent = events.saveAndFlush(Event(title = "Date gathering", startsAt = LocalDateTime.now().plusDays(10),
            capacity = 10, planningMode = mode, status = EventStatus.OPEN, kusbfAssociated = false,
            visibilityType = VisibilityType.PUBLIC, joinPolicy = JoinPolicy.INSTANT, createdByUserId = host.id!!, organizerGroup = group))
        val users = List(applicants) {
            val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
            participants.saveAndFlush(EventParticipant(event = parent, account = account, status = ParticipantStatus.JOINED, joinedAt = LocalDateTime.now()))
            account
        }
        return Fixture(host, parent, users)
    }
    private fun bearer(account: Account) = "Bearer ${jwt.generateAccessToken(account.id)}"
    private data class Fixture(val host: Account, val parent: Event, val users: List<Account>)
    @TestConfiguration
    class PreciseClockConfiguration {
        @Bean @Primary
        fun preciseClock(): Clock = Clock.fixed(
            Instant.ofEpochSecond(Instant.now().epochSecond, 123456789), ZoneId.of("Asia/Seoul"))
    }

    companion object {
        private val mysql = IntegrationMySql("groupize")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
        @JvmStatic @AfterAll fun stopDatabase() = mysql.close()
    }
}
