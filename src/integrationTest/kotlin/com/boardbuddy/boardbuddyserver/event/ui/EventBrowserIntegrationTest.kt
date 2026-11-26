package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

@Tag("browser-e2e")
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "server.address=127.0.0.1",
        "boardbuddy.web.allowed-origins=http://127.0.0.1:5186",
        "boardbuddy.background-jobs.enabled=false",
    ],
)
class EventBrowserIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("event_browser")

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)

        @JvmStatic
        @AfterAll
        fun stopDatabase() = mysql.close()
    }

    @LocalServerPort private var port = 0
    @Autowired private lateinit var accounts: AccountRepository
    @Autowired private lateinit var profiles: AccountProfileRepository
    @Autowired private lateinit var groups: EventOrganizerGroupRepository
    @Autowired private lateinit var events: EventRepository
    @Autowired private lateinit var participants: EventParticipantRepository
    @Autowired private lateinit var jwt: FoundationJwtService
    @Autowired private lateinit var clock: Clock
    @Autowired private lateinit var json: ObjectMapper

    @Test
    fun memberCanJoinAndCancelAnEventThroughTheBuiltWebApp() {
        val webDirectory = requireNotNull(System.getenv("BOARD_BUDDY_E2E_WEB_DIR")) {
            "Set BOARD_BUDDY_E2E_WEB_DIR to the frontend checkout with dependencies installed"
        }
        val host = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        val member = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, userType = AccountType.REGULAR))
        profiles.saveAndFlush(AccountProfile(account = member, displayName = "Browser test member", gender = ProfileGender.FEMALE))
        val organizer = groups.saveAndFlush(EventOrganizerGroup(name = "Browser test organizers"))
        val event = events.saveAndFlush(
            Event(
                title = "Browser test event",
                startsAt = LocalDateTime.now(clock).plusDays(7),
                capacity = 1,
                kusbfAssociated = false,
                status = EventStatus.OPEN,
                visibilityType = VisibilityType.PUBLIC,
                joinPolicy = JoinPolicy.INSTANT,
                createdByUserId = requireNotNull(host.id),
                organizerGroup = organizer,
            )
        )

        val fixture = json.writeValueAsBytes(
            mapOf(
                "apiOrigin" to "http://127.0.0.1:$port",
                "accountId" to requireNotNull(member.id),
                "accessToken" to jwt.generateAccessToken(member.id),
                "eventId" to requireNotNull(event.id),
                "eventTitle" to event.title,
            )
        )
        val browser = ProcessBuilder("node", "ops/test/run-event-browser-e2e.mjs", webDirectory)
            .redirectOutput(ProcessBuilder.Redirect.INHERIT)
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        try {
            browser.outputStream.use { it.write(fixture) }
            check(browser.waitFor(150, TimeUnit.SECONDS)) { "Event browser test timed out" }
            assertThat(browser.exitValue()).describedAs("Event browser exit code").isZero()
        } finally {
            browser.descendants().forEach { it.destroyForcibly() }
            if (browser.isAlive) browser.destroyForcibly()
        }

        val participation = participants.findByEventIdAndAccountId(event.id!!, member.id!!).orElseThrow()
        assertThat(participation.status).isEqualTo(ParticipantStatus.CANCELLED)
        assertThat(participation.cancelledAt).isNotNull()
    }
}
