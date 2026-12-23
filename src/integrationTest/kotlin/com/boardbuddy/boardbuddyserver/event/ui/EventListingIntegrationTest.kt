package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.event.domain.*
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import jakarta.persistence.EntityManager
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.LocalDateTime

@SpringBootTest(properties = ["spring.jpa.properties.hibernate.generate_statistics=true", "boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
@Transactional
class EventListingIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("event_listing")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @Autowired lateinit var em: EntityManager
    @Autowired lateinit var emf: EntityManagerFactory
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var json: ObjectMapper

    private var creatorId = 0L
    private fun account() = Account(status = AccountStatus.ACTIVE).also { em.persist(it); creatorId = it.id!! }
    private fun group() = EventOrganizerGroup(name = "Listing hosts").also { em.persist(it) }
    private fun event(group: EventOrganizerGroup, visibility: VisibilityType = VisibilityType.PUBLIC) = Event(
        title = "Listing event", startsAt = LocalDateTime.of(2027, 1, 1, 9, 0), capacity = 10,
        createdByUserId = creatorId, organizerGroup = group, visibilityType = visibility, joinPolicy = JoinPolicy.INSTANT,
        status = EventStatus.OPEN, kusbfAssociated = false
    ).also { em.persist(it) }

    private fun read(accountId: Long, path: String) = mvc.perform(get(path)
        .header("Authorization", "Bearer ${jwt.generateAccessToken(accountId)}"))
        .andExpect(status().isOk).andReturn().let { json.readTree(it.response.contentAsString).path("data") }

    @Test fun `SQL visibility excludes outsiders and removed participants before slicing`() {
        val user = account(); val hosts = group()
        val draft = event(hosts).also { it.status = EventStatus.DRAFT }
        event(hosts, VisibilityType.LINK_ONLY)
        val visible = event(hosts)
        event(hosts, VisibilityType.INVITE_ONLY)
        val cancelled = event(hosts, VisibilityType.INVITE_ONLY)
        val removed = event(hosts, VisibilityType.INVITE_ONLY)
        em.persist(EventParticipant(event = cancelled, account = user, status = ParticipantStatus.CANCELLED, joinedAt = LocalDateTime.now()))
        em.persist(EventParticipant(event = removed, account = user, status = ParticipantStatus.REMOVED, joinedAt = LocalDateTime.now()))
        em.flush(); em.clear()
        val page = read(user.id!!, "/api/events/page?size=1")
        assertThat(page.path("items")[0].path("id").asLong()).isEqualTo(visible.id)
        assertThat(page.path("hasNext").asBoolean()).isTrue()
        val last = read(user.id!!, "/api/events/page?size=1&page=1")
        assertThat(last.path("items")[0].path("id").asLong()).isEqualTo(cancelled.id)
        assertThat(last.path("hasNext").asBoolean()).isFalse()
        assertThat(read(user.id!!, "/api/dashboard/events/page").path("items").size()).isZero()
        assertThat(read(user.id!!, "/api/events").size()).isEqualTo(2)
        mvc.perform(get("/api/events/${draft.id}").header("Authorization", "Bearer ${jwt.generateAccessToken(user.id)}"))
            .andExpect(status().isNotFound)
    }

    @Test fun `link only participation remains listed and managers can still see drafts`() {
        val user = account(); val hosts = group()
        val admin = account().also { it.isPlatformAdmin = true }
        val linked = event(hosts, VisibilityType.LINK_ONLY)
        event(hosts).also { it.status = EventStatus.DRAFT }
        em.persist(EventParticipant(event = linked, account = user, status = ParticipantStatus.JOINED, joinedAt = LocalDateTime.now()))
        em.flush(); em.clear()
        val memberPage = read(user.id!!, "/api/events/page").path("items")
        assertThat(memberPage.size()).isEqualTo(1)
        assertThat(memberPage[0].path("id").asLong()).isEqualTo(linked.id)
        assertThat(memberPage[0].has("canInviteGuests")).isFalse()
        assertThat(read(admin.id!!, "/api/dashboard/events/page").path("items").size()).isEqualTo(2)
    }

    @Test fun `batch occupancy retains consent holds and Groupize approval semantics`() {
        val user = account(); val another = account(); val hosts = group()
        val normal = event(hosts); val parent = event(hosts).also { it.groupizeEnabled = true }
        val child = event(hosts).also { it.parentEvent = parent }
        em.persist(EventParticipant(event = normal, account = user, status = ParticipantStatus.CONSENT_PENDING,
            consentTargetStatus = ParticipantStatus.JOINED, joinedAt = LocalDateTime.now()))
        em.persist(EventParticipant(event = normal, account = another, status = ParticipantStatus.PENDING, joinedAt = LocalDateTime.now()))
        em.persist(EventParticipant(event = parent, account = user, status = ParticipantStatus.PENDING, joinedAt = LocalDateTime.now()))
        em.persist(EventGroupAssignment(parentEvent = parent, childEvent = child, account = user))
        em.flush(); em.clear()
        val items = read(user.id!!, "/api/events/page").path("items")
        assertThat(items[0].path("joinedCount").asLong()).isEqualTo(1)
        assertThat(items[0].path("currentUserStatus").asString()).isEqualTo("CONSENT_PENDING")
        assertThat(items[1].path("joinedCount").asLong()).isEqualTo(1)
        assertThat(items[2].path("groupizeAdmissionAllowed").asBoolean()).isTrue()
    }

    @Test fun `query count is bounded and page parameters are validated`() {
        val user = account(); val hosts = group()
        repeat(15) { event(hosts) }
        em.flush(); em.clear()
        val statistics = emf.unwrap(SessionFactory::class.java).statistics
        statistics.clear()
        val page = read(user.id!!, "/api/events/page?size=10")
        assertThat(page.path("items").size()).isEqualTo(10)
        assertThat(statistics.prepareStatementCount).isLessThanOrEqualTo(6)
        for (parameters in listOf("size=0", "size=101", "page=-1")) {
            mvc.perform(get("/api/events/page?$parameters").header("Authorization", "Bearer ${jwt.generateAccessToken(user.id)}"))
                .andExpect(status().isBadRequest)
        }
        mvc.perform(get("/api/events/page")).andExpect(status().isUnauthorized)
    }
    @Test fun `anonymous discovery excludes cancelled events before paging`() {
        account(); val hosts = group()
        val start = LocalDateTime.now().plusYears(10)
        event(hosts).also { it.status = EventStatus.CANCELLED; it.startsAt = start }
        val first = event(hosts).also { it.startsAt = start.plusDays(1) }
        event(hosts).also { it.status = EventStatus.CANCELLED; it.startsAt = start.plusDays(2) }
        val last = event(hosts).also { it.status = EventStatus.CLOSED; it.startsAt = start.plusDays(3) }
        em.flush(); em.clear()

        fun page(index: Int) = mvc.perform(get("/api/public/events?size=1&page=$index"))
            .andExpect(status().isOk).andReturn().let { json.readTree(it.response.contentAsString).path("data") }
        val firstPage = page(0)
        assertThat(firstPage.path("items").size()).isEqualTo(1)
        assertThat(firstPage.path("items")[0].path("eventCode").asString()).isEqualTo(first.publicCode)
        assertThat(firstPage.path("hasNext").asBoolean()).isTrue()
        val lastPage = page(1)
        assertThat(lastPage.path("items").size()).isEqualTo(1)
        assertThat(lastPage.path("items")[0].path("eventCode").asString()).isEqualTo(last.publicCode)
        assertThat(lastPage.path("hasNext").asBoolean()).isFalse()
        assertThat(page(2).path("items").size()).isZero()
    }

    @Test fun `anonymous listing filters before paging and exposes only public summaries`() {
        account(); val hosts = group()
        val visible = event(hosts).also { it.startsAt = LocalDateTime.now().plusYears(10); it.allowNonMemberApplications = true }
        event(hosts, VisibilityType.LINK_ONLY).startsAt = visible.startsAt
        event(hosts, VisibilityType.CREW_LIMITED).startsAt = visible.startsAt
        event(hosts, VisibilityType.INVITE_ONLY).startsAt = visible.startsAt
        event(hosts).also { it.status = EventStatus.DRAFT; it.startsAt = visible.startsAt }
        event(hosts).startsAt = LocalDateTime.now().minusYears(1)
        event(hosts).also { it.parentEvent = visible; it.startsAt = visible.startsAt }
        em.flush(); em.clear()
        val statistics = emf.unwrap(SessionFactory::class.java).statistics
        statistics.clear()
        val result = mvc.perform(get("/api/public/events?size=1")).andExpect(status().isOk).andReturn()
        val data = json.readTree(result.response.contentAsString).path("data")
        assertThat(data.path("items").size()).isEqualTo(1)
        assertThat(data.path("items")[0].path("eventCode").asString()).isEqualTo(visible.publicCode)
        assertThat(data.path("hasNext").asBoolean()).isFalse()
        assertThat(statistics.prepareStatementCount).isLessThanOrEqualTo(5)
        for (privateField in listOf("chatUrl", "bankAccountNumber", "phoneNumber", "createdByUserId", "consentItems")) {
            assertThat(data.path("items")[0].has(privateField)).isFalse()
        }
        assertThat(result.response.getHeader("Cache-Control")).contains("no-store")
        for (parameters in listOf("size=0", "size=31", "page=-1")) {
            mvc.perform(get("/api/public/events?$parameters")).andExpect(status().isBadRequest)
        }
    }

}
