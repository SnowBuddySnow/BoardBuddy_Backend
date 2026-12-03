package com.boardbuddy.boardbuddyserver.e2e

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.application.CrewInvitationService
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupMembershipRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventOrganizerGroupRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventParticipantRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.EventRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

@Tag("browser-e2e")
@Import(BrowserJourneyIntegrationTest.WinterClock::class)
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "server.address=127.0.0.1",
        "boardbuddy.web.allowed-origins=http://127.0.0.1:5186",
        "boardbuddy.background-jobs.enabled=false",
    ],
)
class BrowserJourneyIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("browser_e2e")

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @TestConfiguration(proxyBeanMethods = false)
    class WinterClock {
        @Bean
        @Primary
        fun winterClock(): Clock = Clock.fixed(Instant.parse("2026-11-15T03:00:00Z"), ZoneId.of("Asia/Seoul"))
    }

    @LocalServerPort private var port = 0
    @Autowired private lateinit var accounts: AccountRepository
    @Autowired private lateinit var profiles: AccountProfileRepository
    @Autowired private lateinit var groups: EventOrganizerGroupRepository
    @Autowired private lateinit var groupMemberships: EventOrganizerGroupMembershipRepository
    @Autowired private lateinit var events: EventRepository
    @Autowired private lateinit var participants: EventParticipantRepository
    @Autowired private lateinit var crews: CoreCrewRepository
    @Autowired private lateinit var memberships: CrewMembershipRepository
    @Autowired private lateinit var invitations: CrewInvitationService
    @Autowired private lateinit var refreshTokens: RefreshTokenService
    @Autowired private lateinit var passes: com.boardbuddy.boardbuddyserver.reservation.application.SeasonPassService
    @Autowired private lateinit var bookings: ReservationBookingRepository
    @Autowired private lateinit var jwt: FoundationJwtService
    @Autowired private lateinit var clock: Clock
    @Autowired private lateinit var json: ObjectMapper

    @Test
    fun hostCanPublishAnEventAndMemberCanJoinAndCancel() {
        val host = createMember("Browser event host")
        val hostCrew = createCrew("Browser event host crew")
        addMembership(host, hostCrew, CrewRole.CREW_CAPTAIN)
        val member = createMember("Browser test member")
        val organizer = groups.saveAndFlush(EventOrganizerGroup(name = "Browser test organizers"))
        groupMemberships.saveAndFlush(EventOrganizerGroupMembership(
            eventOrganizerGroup = organizer,
            account = host,
            crew = hostCrew,
            role = EventOrganizerGroupRole.EVENT_GROUP_OWNER,
        ))
        val title = "Browser test event"
        val startsAt = LocalDateTime.now(clock).plusDays(7)

        runBrowserJourney(
            "event-registration",
            listOf(session(host), session(member)),
            mapOf(
                "organizerName" to organizer.name,
                "hostCrewName" to hostCrew.name,
                "eventTitle" to title,
                "eventStartsAt" to startsAt.toString(),
            )
        )

        val event = events.findAll().single { it.createdByUserId == host.id && it.title == title }
        assertThat(event.hostCrew?.id).isEqualTo(hostCrew.id)
        assertThat(event.title).isEqualTo(title)
        assertThat(event.startsAt).isEqualTo(startsAt)
        assertThat(event.status).isEqualTo(EventStatus.OPEN)
        val participation = participants.findByEventIdAndAccountId(event.id!!, member.id!!).orElseThrow()
        assertThat(participation.status).isEqualTo(ParticipantStatus.CANCELLED)
        assertThat(participation.cancelledAt).isNotNull()
    }

    @Test
    fun crewInviteRefreshesTheSessionAndPersistsTheNewMembership() {
        val crew = createCrew("Browser invite crew", autoJoin = true)
        val captain = createMember("Browser invite captain")
        addMembership(captain, crew, CrewRole.CREW_CAPTAIN)
        val applicant = createMember("Browser invite applicant")
        val invitation = invitations.create(captain.id!!, crew.id!!, hours = 1, maxUses = 1)

        runBrowserJourney(
            "crew-invitation",
            listOf(BrowserSession(applicant.id!!, "rejected-test-access-token", refreshTokens.issue(applicant.id!!))),
            mapOf("invitationToken" to invitation.token, "crewName" to crew.name)
        )

        val membership = memberships.findByAccountAndCrewAndStatus(applicant, crew, CrewMembershipStatus.ACTIVE).orElseThrow()
        assertThat(membership.role).isEqualTo(CrewRole.CREW_MEMBER)
        assertThat(invitations.list(captain.id!!, crew.id!!).single().useCount).isEqualTo(1)
    }

    @Test
    fun reservationCancellationPromotesTheWaitingMember() {
        val crew = createCrew("Browser reservation crew")
        val first = createMember("Browser confirmed member")
        val second = createMember("Browser waitlisted member")
        addMembership(first, crew)
        addMembership(second, crew)
        val captain = createMember("Browser reservation captain")
        addMembership(captain, crew, CrewRole.CREW_CAPTAIN)
        listOf(first, second).forEach { account ->
            passes.update(captain.id!!, crew.id!!, account.id!!,
                com.boardbuddy.boardbuddyserver.reservation.application.SeasonPassService.PassCommand(
                    "테스트 이용권", LocalDate.now(clock).minusDays(1), LocalDate.now(clock).plusDays(10), null))
        }
        val date = LocalDate.now(clock).plusDays(1)

        runBrowserJourney(
            "reservation-waitlist",
            listOf(session(first), session(second)),
            mapOf("date" to date.toString())
        )

        val cancelled = bookings.findAllPersonalBookings(first.id!!).single()
        val promoted = bookings.findAllPersonalBookings(second.id!!).single()
        assertThat(cancelled.status).isEqualTo(ReservationStatus.CANCELED)
        assertThat(promoted.status).isEqualTo(ReservationStatus.CONFIRMED)
    }

    private fun createMember(name: String): Account {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE, userType = AccountType.REGULAR))
        profiles.saveAndFlush(AccountProfile(account = account, displayName = name, gender = ProfileGender.FEMALE))
        return account
    }

    private fun createCrew(name: String, autoJoin: Boolean = false) =
        crews.saveAndFlush(CoreCrew(
            name = name,
            status = CrewStatus.ACTIVE,
            crewPinHash = "test",
            crewPin = "1234",
            dailyCapacity = 1,
            inviteLinkAutoJoinEnabled = autoJoin,
        ))

    private fun addMembership(account: Account, crew: CoreCrew, role: CrewRole = CrewRole.CREW_MEMBER) {
        memberships.saveAndFlush(CrewMembership(
            account = account,
            crew = crew,
            role = role,
            managerAccess = role == CrewRole.CREW_CAPTAIN,
            status = CrewMembershipStatus.ACTIVE,
            joinedAt = LocalDateTime.now(clock),
        ))
    }

    private data class BrowserSession(val accountId: Long, val accessToken: String, val refreshToken: String? = null)

    private fun session(account: Account) = BrowserSession(account.id!!, jwt.generateAccessToken(account.id))

    private fun runBrowserJourney(journey: String, sessions: List<BrowserSession>, data: Map<String, Any>) {
        val webDirectory = requireNotNull(System.getenv("BOARD_BUDDY_E2E_WEB_DIR")) {
            "Set BOARD_BUDDY_E2E_WEB_DIR to the frontend checkout with dependencies installed"
        }
        val fixture = json.writeValueAsBytes(data + mapOf(
            "apiOrigin" to "http://127.0.0.1:$port",
            "journey" to journey,
            "clockTime" to clock.instant().toString(),
            "sessions" to sessions,
        ))
        val browser = ProcessBuilder("node", "ops/test/run-browser-e2e.mjs", webDirectory)
            .redirectOutput(ProcessBuilder.Redirect.INHERIT)
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        try {
            browser.outputStream.use { it.write(fixture) }
            check(browser.waitFor(150, TimeUnit.SECONDS)) { "$journey browser test timed out" }
            assertThat(browser.exitValue()).describedAs("$journey browser exit code").isZero()
        } finally {
            browser.descendants().forEach { it.destroyForcibly() }
            if (browser.isAlive) browser.destroyForcibly()
        }
    }
}
