package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationSender
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationUnavailableException
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventGuestPhoneChallengeRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = ["boardbuddy.features.event-guest-verification-enabled=true", "boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
@Import(EventApiIntegrationTest.ScenarioClockConfiguration::class)
class EventGuestVerificationIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("event_guest_verification")
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
        @JvmStatic
        @AfterAll
        fun stopDatabase() = mysql.close()
    }

    @Autowired private lateinit var mvc: MockMvc
    @Autowired private lateinit var json: ObjectMapper
    @Autowired private lateinit var accounts: AccountRepository
    @Autowired private lateinit var groups: EventOrganizerGroupRepository
    @Autowired private lateinit var events: EventRepository
    @Autowired private lateinit var challenges: EventGuestPhoneChallengeRepository
    @Autowired private lateinit var jwt: FoundationJwtService
    @Autowired private lateinit var clock: EventApiIntegrationTest.ScenarioClock
    @MockitoBean private lateinit var sender: PhoneVerificationSender

    @BeforeEach
    fun resetClock() = clock.reset()

    @Test
    fun onlyManagersIssueLinksAndSignedOutPreviewRespectsEligibilityAndOpening() {
        val admin = account(admin = true)
        val member = account()
        val event = event(admin, approval = true, applicationStartsAt = LocalDateTime.now(clock).plusMinutes(3))
        val base = dashboard(event)
        mvc.perform(get(base)).andExpect(status().isUnauthorized)
        mvc.perform(post("$base/link").header("Authorization", bearer(member))).andExpect(status().isForbidden)
        mvc.perform(get(base).header("Authorization", bearer(admin)))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.linkActive").value(false))
        val link = issue(admin, event)
        preview(link).andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.data.registration").value("UPCOMING"))
        start(link, "010-0000-0001").andExpect(status().isBadRequest)
        verifyNoInteractions(sender)

        clock.advance(Duration.ofMinutes(3))
        preview(link).andExpect(status().isOk).andExpect(jsonPath("$.data.registration").value("OPEN"))
        event.visibilityType = VisibilityType.CREW_LIMITED
        events.saveAndFlush(event)
        preview(link).andExpect(status().isNotFound)
        start(link, "010-0000-0001").andExpect(status().isBadRequest)
        verifyNoInteractions(sender)
    }

    @Test
    fun challengeIsBoundToTheCurrentLinkAndCodeCanBeConfirmedOnce() {
        val admin = account(admin = true)
        val event = event(admin)
        val link = issue(admin, event)
        val otherLink = issue(admin, event(admin))
        val sent = captureSms()
        val challenge = field(start(link, "010-0000-0002")
            .andExpect(status().isOk).andExpect(header().string("Cache-Control", "no-store")), "challengeId")
        assertThat(sent.single().first).isEqualTo("+821000000002")
        val code = sent.single().second
        confirm(otherLink, challenge, code).andExpect(status().isBadRequest)
        val proof = field(confirm(link, challenge, code).andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store")), "proofToken")
        val row = challenges.findById(challenge).orElseThrow()
        assertThat(row.phoneHash).hasSize(64).doesNotContain("01000000002")
        assertThat(row.codeHash).isNull()
        assertThat(row.proofHash).hasSize(64).isNotEqualTo(proof)
        confirm(link, challenge, code).andExpect(status().isBadRequest)

        val rotated = issue(admin, event)
        preview(link).andExpect(status().isNotFound)
        confirm(rotated, challenge, code).andExpect(status().isBadRequest)
        mvc.perform(delete("${dashboard(event)}/link").header("Authorization", bearer(admin)))
            .andExpect(status().isNoContent)
        preview(rotated).andExpect(status().isNotFound)
    }

    @Test
    fun cooldownResendExpiryAndAttemptLimitEnforceVerificationBoundaries() {
        val admin = account(admin = true)
        val link = issue(admin, event(admin))
        val sent = captureSms()
        val first = field(start(link, "010-0000-0003").andExpect(status().isOk), "challengeId")
        start(link, "+82 10-0000-0003").andExpect(status().isTooManyRequests)
            .andExpect(header().string("Retry-After", "60"))
        clock.advance(Duration.ofSeconds(60))
        val next = field(start(link, "010-0000-0003").andExpect(status().isOk), "challengeId")
        confirm(link, first, sent.first().second).andExpect(status().isBadRequest)
        repeat(5) { confirm(link, next, "111111").andExpect(status().isBadRequest) }
        confirm(link, next, sent.last().second).andExpect(status().isBadRequest)
        assertThat(challenges.findById(next).orElseThrow().failedAttempts).isEqualTo(5)

        val expiring = field(start(link, "010-0000-0004").andExpect(status().isOk), "challengeId")
        clock.advance(Duration.ofMinutes(5))
        confirm(link, expiring, sent.last().second).andExpect(status().isBadRequest)
    }

    @Test
    fun concurrentEventsShareTheSamePhoneCooldown() {
        val admin = account(admin = true)
        val links = listOf(issue(admin, event(admin)), issue(admin, event(admin)))
        val startTogether = CountDownLatch(1)
        Executors.newFixedThreadPool(2).use { executor ->
            val attempts = links.map { link ->
                executor.submit<Int> {
                    check(startTogether.await(5, TimeUnit.SECONDS))
                    start(link, "010-0000-0006").andReturn().response.status
                }
            }
            startTogether.countDown()
            val statuses = attempts.map { it.get(10, TimeUnit.SECONDS) }
            assertThat(statuses).containsExactlyInAnyOrder(200, 429)
        }
    }

    @Test
    fun failedProviderRequestStillCountsAgainstTheCooldown() {
        val admin = account(admin = true)
        val link = issue(admin, event(admin))
        doAnswer { throw PhoneVerificationUnavailableException("Synthetic SMS failure") }
            .`when`(sender).sendVerificationCode(any(), any())
        start(link, "010-0000-0005").andExpect(status().isServiceUnavailable)
        start(link, "010-0000-0005").andExpect(status().isTooManyRequests)
    }

    private fun captureSms(): MutableList<Pair<String, String>> {
        val sent = mutableListOf<Pair<String, String>>()
        doAnswer { call -> sent.add(call.getArgument<String>(0) to call.getArgument<String>(1)); null }
            .`when`(sender).sendVerificationCode(any(), any())
        return sent
    }

    private fun account(admin: Boolean = false): Account =
        accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = admin))

    private fun event(admin: Account, approval: Boolean = false, applicationStartsAt: LocalDateTime? = null): Event =
        events.saveAndFlush(Event(title = "Guest verification fixture", startsAt = LocalDateTime.now(clock).plusDays(1),
            applicationStartsAt = applicationStartsAt, capacity = 30, createdByUserId = admin.id!!,
            organizerGroup = groups.saveAndFlush(EventOrganizerGroup(name = "Guest verification hosts")),
            status = EventStatus.OPEN, visibilityType = VisibilityType.LINK_ONLY, kusbfAssociated = false,
            joinPolicy = if (approval) JoinPolicy.APPROVAL_REQUIRED else JoinPolicy.INSTANT))

    private fun bearer(account: Account) = "Bearer ${jwt.generateAccessToken(account.id!!)}"

    private fun dashboard(event: Event) = "/api/dashboard/events/${event.id}/guest-verification"

    private fun issue(admin: Account, event: Event): String =
        field(mvc.perform(post("${dashboard(event)}/link").header("Authorization", bearer(admin)))
            .andExpect(status().isOk), "linkToken")

    private fun preview(link: String) = publicPost("preview", mapOf("linkToken" to link))
    private fun start(link: String, phone: String) = publicPost("phone", mapOf("linkToken" to link, "phoneNumber" to phone))
    private fun confirm(link: String, challenge: String, code: String) = publicPost("phone/confirm",
        mapOf("linkToken" to link, "challengeId" to challenge, "code" to code))

    private fun publicPost(path: String, body: Map<String, String>) =
        mvc.perform(post("/api/public/event-guest-verification/$path")
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))

    private fun field(result: ResultActions, name: String) =
        json.readTree(result.andReturn().response.contentAsString).path("data").path(name).asString()
}
