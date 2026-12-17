package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.*
import com.boardbuddy.boardbuddyserver.account.infrastructure.*
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import com.boardbuddy.boardbuddyserver.reservation.domain.*
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.*
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.*
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import java.time.*
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// Staging makes RELEASE flags default ON, so the cleaning-draw routes are reachable unless a test turns them off.
@SpringBootTest(properties = ["boardbuddy.feature-flags.environment=staging", "boardbuddy.background-jobs.enabled=false"])
@AutoConfigureMockMvc
class CleaningDrawIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("cleaning_draw")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var profiles: AccountProfileRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var bookings: ReservationBookingRepository
    @Autowired lateinit var days: ReservationDayRepository
    @Autowired lateinit var service: CleaningDrawService
    @Autowired lateinit var jwt: FoundationJwtService
    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var clock: Clock
    @Autowired lateinit var flags: FeatureFlags
    @AfterEach fun resetFlag() {
        jdbc.update("DELETE FROM feature_flags WHERE flag_key=?", ReleaseFlags.CLEANING_DRAW)
        flags.cache.expire()
    }
    private val date = LocalDate.of(2026, 12, 20)

    private fun crew() = crews.saveAndFlush(CoreCrew(name = "Cleaning ${UUID.randomUUID()}", status = CrewStatus.ACTIVE,
        dailyCapacity = 20, capacityLimited = false, reservationPeriodLimitDays = 0, crewPin = "1234", crewPinHash = "test"))
    private fun member(crew: CoreCrew, manager: Boolean = false): Account {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        profiles.saveAndFlush(AccountProfile(account = account, displayName = "청소버디${account.id}", gender = ProfileGender.FEMALE))
        memberships.saveAndFlush(CrewMembership(account = account, crew = crew, role = if (manager) CrewRole.CREW_CAPTAIN else CrewRole.CREW_MEMBER,
            status = CrewMembershipStatus.ACTIVE, joinedAt = date.atStartOfDay()))
        return account
    }
    private fun stay(crew: CoreCrew, account: Account, status: ReservationStatus = ReservationStatus.CONFIRMED): ReservationBooking {
        val day = days.findBySeasonHouseAndReservationDate(crew.requireActiveSeasonHouse(), date).orElseGet {
            days.saveAndFlush(ReservationDay(seasonHouse = crew.requireActiveSeasonHouse(), reservationDate = date))
        }
        return bookings.saveAndFlush(ReservationBooking(reservationDay = day, bookingCrew = crew, participantAccount = account, requestedByAccount = account, status = status))
    }
    private fun command(ids: List<Long>, count: Int = 1) = CleaningDrawService.PreviewCommand(date, UUID.randomUUID().toString(), ids, count)

    @Test fun `preview is idempotent but not published until confirmation and survives a later HTTP read`() {
        val crew = crew(); val manager = member(crew, true); val alice = member(crew); val bob = member(crew); val waiting = member(crew)
        stay(crew, alice); stay(crew, bob); stay(crew, waiting, ReservationStatus.WAITING)
        val input = command(listOf(alice.id!!, bob.id!!), 2)
        val preview = service.preview(manager.id!!, crew.id!!, input)
        assertThat(preview.winners.map { it.accountId }).containsExactlyInAnyOrder(alice.id, bob.id)
        assertThat(service.preview(manager.id!!, crew.id!!, input).id).isEqualTo(preview.id)
        assertThat(service.day(manager.id!!, crew.id!!, date).draws).isEmpty()
        assertThat(service.day(manager.id!!, crew.id!!, date).eligibleMembers.map { it.accountId }).containsExactlyInAnyOrder(alice.id, bob.id)
        assertThatThrownBy { service.preview(manager.id!!, crew.id!!, input.copy(winnerCount = 1)) }.isInstanceOf(OptimisticLockingFailureException::class.java)
        val path = "/api/crews/${crew.id}/season-house/cleaning-draws"
        mvc.perform(post("$path/${preview.id}/confirm").header("Authorization", "Bearer ${jwt.generateAccessToken(manager.id)}")
            .contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.winners.length()").value(2))
        service.confirm(manager.id!!, crew.id!!, preview.id, null)
        mvc.perform(get(path).param("date", date.toString()).header("Authorization", "Bearer ${jwt.generateAccessToken(manager.id)}"))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.draws.length()").value(1))
            .andExpect(jsonPath("$.data.draws[0].id").value(preview.id))
        assertThatThrownBy { service.preview(manager.id!!, crew.id!!, command(listOf(waiting.id!!))) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test fun `concurrent redraw confirmations preserve history and reject the stale result`() {
        val crew = crew(); val manager = member(crew, true); val second = member(crew, true); val alice = member(crew); stay(crew, alice)
        val first = service.preview(manager.id!!, crew.id!!, command(listOf(alice.id!!)))
        service.confirm(manager.id!!, crew.id!!, first.id, null)
        val previews = listOf(manager, second).map { actor -> service.preview(actor.id!!, crew.id!!, command(listOf(alice.id!!))) }
        assertThatThrownBy { service.confirm(manager.id!!, crew.id!!, previews[0].id, " ") }.isInstanceOf(IllegalArgumentException::class.java)
        val gate = CountDownLatch(1); val executor = Executors.newFixedThreadPool(2)
        try {
            val calls = listOf(manager, second).mapIndexed { index, actor -> executor.submit(Callable {
                gate.await(); runCatching { service.confirm(actor.id!!, crew.id!!, previews[index].id, "대상자 재확인") }
            }) }
            gate.countDown()
            val results = calls.map { it.get(20, TimeUnit.SECONDS) }
            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(results.single { it.isFailure }.exceptionOrNull()).isInstanceOf(OptimisticLockingFailureException::class.java)
        } finally { executor.shutdownNow() }
        val history = service.day(manager.id!!, crew.id!!, date).draws
        assertThat(history).hasSize(2)
        assertThat(history.first().previousDrawId).isEqualTo(first.id)
        assertThat(history.first().redrawReason).isEqualTo("대상자 재확인")
        assertThat(history.last().id).isEqualTo(first.id)
    }

    @Test fun `changed candidates expired previews and unauthorized users cannot confirm`() {
        val crew = crew(); val manager = member(crew, true); val alice = member(crew); val booking = stay(crew, alice)
        val path = "/api/crews/${crew.id}/season-house/cleaning-draws"
        mvc.perform(get(path).param("date", date.toString())).andExpect(status().isUnauthorized)
        mvc.perform(get(path).param("date", date.toString()).header("Authorization", "Bearer ${jwt.generateAccessToken(alice.id)}")).andExpect(status().isForbidden)
        val foreignManager = member(crew(), true)
        mvc.perform(get(path).param("date", date.toString()).header("Authorization", "Bearer ${jwt.generateAccessToken(foreignManager.id)}")).andExpect(status().isForbidden)
        assertThatThrownBy { service.preview(manager.id!!, crew.id!!, command(emptyList())) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { service.preview(manager.id!!, crew.id!!, command(listOf(alice.id!!), 2)) }.isInstanceOf(IllegalArgumentException::class.java)
        val expired = service.preview(manager.id!!, crew.id!!, command(listOf(alice.id!!)))
        jdbc.update("UPDATE cleaning_draws SET created_at=? WHERE id=?", LocalDateTime.now(clock).minusMinutes(31), expired.id)
        assertThatThrownBy { service.confirm(manager.id!!, crew.id!!, expired.id, null) }.isInstanceOf(IllegalArgumentException::class.java)
        val preview = service.preview(manager.id!!, crew.id!!, command(listOf(alice.id!!)))
        booking.status = ReservationStatus.CANCELED; bookings.saveAndFlush(booking)
        assertThatThrownBy { service.confirm(manager.id!!, crew.id!!, preview.id, null) }.isInstanceOf(IllegalArgumentException::class.java)
        assertThat(service.day(manager.id!!, crew.id!!, date).draws).isEmpty()
    }

    @Test fun `preview confirm and history all work over HTTP while the release flag is on`() {
        val crew = crew(); val manager = member(crew, true); val alice = member(crew); val bob = member(crew); stay(crew, alice); stay(crew, bob)
        val path = "/api/crews/${crew.id}/season-house/cleaning-draws"
        val auth = "Bearer ${jwt.generateAccessToken(manager.id)}"
        val body = """{"date":"$date","requestKey":"${UUID.randomUUID()}","candidateAccountIds":[${alice.id},${bob.id}],"winnerCount":1}"""
        val previewJson = mvc.perform(post("$path/preview").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.winners.length()").value(1))
            .andReturn().response.contentAsString
        val drawId = com.jayway.jsonpath.JsonPath.read<Number>(previewJson, "$.data.id").toLong()
        mvc.perform(get(path).param("date", date.toString()).header("Authorization", auth))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.draws.length()").value(0))
        mvc.perform(post("$path/$drawId/confirm").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.id").value(drawId))
        mvc.perform(get(path).param("date", date.toString()).header("Authorization", auth))
            .andExpect(status().isOk).andExpect(jsonPath("$.data.draws.length()").value(1))
            .andExpect(jsonPath("$.data.draws[0].id").value(drawId))
    }

    @Test fun `every cleaning draw route is hidden and writes nothing while the release flag is off`() {
        val crew = crew(); val manager = member(crew, true); val alice = member(crew); stay(crew, alice)
        val draft = service.preview(manager.id!!, crew.id!!, command(listOf(alice.id!!)))
        jdbc.update("INSERT INTO feature_flags (flag_key,enabled) VALUES (?,false)", ReleaseFlags.CLEANING_DRAW)
        flags.cache.expire()
        val before = jdbc.queryForObject("SELECT COUNT(*) FROM cleaning_draws", Long::class.java)
        val path = "/api/crews/${crew.id}/season-house/cleaning-draws"
        val auth = "Bearer ${jwt.generateAccessToken(manager.id)}"
        val body = """{"date":"$date","requestKey":"${UUID.randomUUID()}","candidateAccountIds":[${alice.id}],"winnerCount":1}"""
        listOf(
            get(path).param("date", date.toString()),
            post("$path/preview").contentType(MediaType.APPLICATION_JSON).content(body),
            post("$path/${draft.id}/confirm").contentType(MediaType.APPLICATION_JSON).content("{}"),
        ).forEach { request ->
            mvc.perform(request.header("Authorization", auth))
                .andExpect(status().isNotFound).andExpect(jsonPath("$.message").value("FEATURE_NOT_AVAILABLE"))
        }
        mvc.perform(get(path).param("date", date.toString())).andExpect(status().isUnauthorized)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM cleaning_draws", Long::class.java)).isEqualTo(before)
        assertThat(service.day(manager.id!!, crew.id!!, date).draws).isEmpty()
    }
}
