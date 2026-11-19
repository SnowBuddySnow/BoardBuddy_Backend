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
import org.junit.jupiter.api.AfterAll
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
        @JvmStatic @AfterAll fun stopDatabase() = mysql.close()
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
}
