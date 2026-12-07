package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.*
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.boot.test.web.server.LocalServerPort
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import java.nio.file.Files
import java.nio.file.Path
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "boardbuddy.background-jobs.enabled=false",
    "server.address=127.0.0.1",
    "spring.datasource.hikari.maximum-pool-size=16",
    "spring.datasource.hikari.connection-timeout=120000"
])
@Timeout(180)
class WaitlistConcurrencyIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("waitlist_concurrency")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @Autowired lateinit var service: ReservationBookingService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var days: ReservationDayRepository
    @Autowired lateinit var guests: ReservationGuestRepository
    @Autowired lateinit var passes: SeasonPassRepository
    @Autowired lateinit var tx: TransactionTemplate
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var clock: Clock
    @Autowired lateinit var jwt: FoundationJwtService
    @LocalServerPort var port: Int = 0

    private data class Fixture(val crew: CoreCrew, val members: List<Account>, val date: LocalDate)
    private fun fixture(capacity: Int, count: Int): Fixture = tx.execute {
        val crew = crews.saveAndFlush(CoreCrew(name = "Synthetic waitlist rush", status = CrewStatus.ACTIVE,
            dailyCapacity = capacity, capacityLimited = true, reservationPeriodLimitDays = 7,
            crewPin = "1234", crewPinHash = "test-only"))
        val members = (1..count).map {
            val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
            memberships.save(CrewMembership(account = account, crew = crew, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now(clock)))
            account
        }
        Fixture(crew, members, LocalDate.now(clock).plusDays(2))
    }!!

    private fun reserve(f: Fixture, account: Account) =
        service.reserveMember(account.id!!, f.crew.id!!, f.date, stayPolicyVersion = 1)

    // All tasks are in flight together without allocating 1,000 native threads. The real
    // connection pool and day/link locks provide backpressure, just as in the application.
    private fun <T> overlap(requests: List<() -> T>): List<T> {
        val ready = CountDownLatch(requests.size)
        val start = CountDownLatch(1)
        Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            val futures = requests.map { request -> executor.submit<T> {
                ready.countDown()
                check(start.await(15, TimeUnit.SECONDS))
                request()
            } }
            check(ready.await(15, TimeUnit.SECONDS))
            start.countDown()
            return futures.map { it.get(150, TimeUnit.SECONDS) }
        }
    }

    private fun rows(dayId: Long) = jdbc.queryForList(
        "select id, participant_account_id, status, waitlist_position from reservations where reservation_day_id = ? order by id", dayId)
    private fun dayId(f: Fixture): Long = jdbc.queryForObject(
        "select id from reservation_days where season_house_id = ? and reservation_date = ?",
        Long::class.java, f.crew.requireActiveSeasonHouse().id, f.date)!!

    @Test
    @EnabledIfEnvironmentVariable(named = "BOARD_BUDDY_K6_BIN", matches = ".+")
    fun k6SmokeUsesRealAuthenticatedHttpAndMysqlForNewAndReplayedBookings() {
        val f = fixture(1, 5)
        reserve(f, f.members.first())
        val tokenFile = Files.createTempFile("boardbuddy-k6-users-", ".json")
        val output = Path.of("build", "reports", "k6")
        Files.createDirectories(output)
        try {
            for (writeMode in listOf("unique", "replay")) {
                val participants = if (writeMode == "unique") f.members.drop(1) else listOf(f.members[1])
                Files.writeString(tokenFile, participants.joinToString(prefix = "[", postfix = "]") {
                    """{"accountId":${it.id},"token":"${jwt.generateAccessToken(it.id)}"}"""
                })
                val origin = "http://127.0.0.1:$port"
                val log = output.resolve("$writeMode.log")
                val builder = ProcessBuilder(System.getenv("BOARD_BUDDY_K6_BIN"), "run", "--quiet", "ops/load/waitlist.js")
                    .redirectErrorStream(true).redirectOutput(log.toFile())
                builder.environment().putAll(mapOf("BASE_URL" to origin, "CONFIRM_TARGET" to origin,
                    "TARGET_ENV" to "local", "MODE" to "smoke", "CREW_ID" to f.crew.id.toString(),
                    "RESERVATION_DATE" to f.date.toString(), "USERS_FILE" to tokenFile.toString(),
                    "WRITE_MODE" to writeMode, "READS_PER_WRITE" to "2"))
                val process = builder.start()
                if (!process.waitFor(40, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    error("k6 timed out; see $log")
                }
                assertThat(process.exitValue()).withFailMessage("k6 failed; see %s", log).isZero()
            }
            val finalRows = rows(dayId(f))
            assertThat(finalRows.count { it["status"] == "WAITING" }).isGreaterThanOrEqualTo(2)
            assertThat(finalRows.map { it["participant_account_id"] }.distinct()).hasSize(finalRows.size)
        } finally {
            Files.deleteIfExists(tokenFile)
        }
    }

    @Test
    fun thousandOverlappingRegistrationsReturnOneStableNumberPerParticipant() {
        val f = fixture(1, 251)
        reserve(f, f.members.first()) // Keep every rush applicant in WAITING.
        val applicants = f.members.drop(1)
        val results = overlap(List(1000) { index -> { applicants[index % applicants.size].id!! to reserve(f, applicants[index % applicants.size]) } })
        assertThat(results).hasSize(1000)
        results.groupBy { it.first }.values.forEach { retries ->
            assertThat(retries.map { it.second.reservationId }.distinct()).hasSize(1)
            assertThat(retries.map { it.second.waitlistPosition }.distinct()).hasSize(1)
            assertThat(retries.map { it.second.status }.distinct()).containsExactly(ReservationStatus.WAITING)
        }
        val finalRows = rows(dayId(f))
        assertThat(finalRows).hasSize(251)
        assertThat(finalRows.map { it["participant_account_id"] }.distinct()).hasSize(251)
        val waiting = finalRows.filter { it["status"] == "WAITING" }
        // The day lock, not thread submission or HTTP response order, determines FIFO.
        // IDs are inserted under that same lock. In this no-cancel scenario positions are contiguous.
        assertThat(waiting.map { it["waitlist_position"] }).containsExactlyElementsOf((1..250).toList())
        results.forEach { (_, result) ->
            val row = waiting.single { (it["id"] as Number).toLong() == result.reservationId }
            assertThat(row["waitlist_position"]).isEqualTo(result.waitlistPosition)
        }
        assertThat(finalRows.count { it["status"] == "CONFIRMED" }).isEqualTo(1)
    }

    @Test
    fun fiftyConcurrentCancellationsAndPromotionWorkersPromoteExactlyFirstFiftyOnce() {
        val f = fixture(50, 125)
        val registered = f.members.map { reserve(f, it) }
        val dayId = dayId(f)
        val originalQueue = registered.filter { it.status == ReservationStatus.WAITING }.sortedBy { it.waitlistPosition }
        assertThat(originalQueue).hasSize(75)
        val cancel = registered.take(50).mapIndexed { index, booking -> {
            service.cancelReservation(f.members[index].id!!, f.crew.id!!, booking.reservationId!!)
            Unit
        } }
        overlap(cancel + List(8) { { service.reconcileWaitingDay(dayId) } })
        // Retried cancellations may be rejected by the existing API policy; they must not
        // release another seat. Repeated workers must also be harmless after the race.
        registered.take(50).forEachIndexed { index, booking ->
            assertThatThrownBy { service.cancelReservation(f.members[index].id!!, f.crew.id!!, booking.reservationId!!) }
                .isInstanceOf(IllegalArgumentException::class.java)
        }
        overlap(List(8) { { service.reconcileWaitingDay(dayId) } })
        val finalRows = rows(dayId)
        assertThat(finalRows.count { it["status"] == "CANCELED" }).isEqualTo(50)
        assertThat(finalRows.filter { it["status"] == "CONFIRMED" }.map { (it["id"] as Number).toLong() })
            .containsExactlyElementsOf(originalQueue.take(50).map { it.reservationId!! })
        assertThat(finalRows.filter { it["status"] == "WAITING" }.map { it["waitlist_position"] })
            .containsExactlyElementsOf((51..75).toList())
        val jobs = jdbc.queryForList("""select j.reservation_id, count(*) as n from stay_notification_jobs j
            join reservations r on r.id = j.reservation_id
            where r.reservation_day_id = ? and j.type = 'RESERVATION_PROMOTED' group by j.reservation_id order by j.reservation_id""", dayId)
        assertThat(jobs.map { (it["reservation_id"] as Number).toLong() })
            .containsExactlyElementsOf(originalQueue.take(50).map { it.reservationId!! })
        assertThat(jobs.map { (it["n"] as Number).toInt() }).containsOnly(1)
    }

    @Test
    fun confirmedRetryPreservesPolicyFeeAndNotificationJobsButCancelAllowsNewBooking() {
        val f = fixture(1, 1)
        val member = f.members.single()
        val membership = memberships.findByAccountAndCrewAndStatus(member, f.crew, CrewMembershipStatus.ACTIVE).orElseThrow()
        passes.saveAndFlush(SeasonPass(membership = membership, name = "One night synthetic pass",
            startsOn = f.date, endsOn = f.date, totalNights = 1, perNightFeeKrw = 5000,
            updatedBy = member.id!!, updatedAt = LocalDateTime.now(clock)))
        val first = reserve(f, member)
        val chargesBefore = jdbc.queryForList("select id, amount_krw from stay_charges where reservation_id = ?", first.reservationId)
        assertThat(chargesBefore).hasSize(1)
        assertThat(chargesBefore.single()["amount_krw"]).isEqualTo(5000)
        val before = jdbc.queryForMap("select stay_policy_accepted_at, confirmed_at from reservations where id = ?", first.reservationId)
        val jobsBefore = jdbc.queryForList("select id from stay_notification_jobs where reservation_id = ?", first.reservationId)
        val replay = reserve(f, member)
        assertThat(replay.reservationId).isEqualTo(first.reservationId)
        assertThat(jdbc.queryForList("select id, amount_krw from stay_charges where reservation_id = ?", first.reservationId)).isEqualTo(chargesBefore)
        assertThat(jdbc.queryForMap("select stay_policy_accepted_at, confirmed_at from reservations where id = ?", first.reservationId)).isEqualTo(before)
        assertThat(jdbc.queryForList("select id from stay_notification_jobs where reservation_id = ?", first.reservationId)).isEqualTo(jobsBefore)
        assertThatThrownBy { service.reserveMember(member.id!!, f.crew.id!!, f.date, stayPolicyVersion = null) }
            .isInstanceOf(IllegalArgumentException::class.java)
        service.cancelReservation(member.id!!, f.crew.id!!, first.reservationId!!)
        assertThat(reserve(f, member).reservationId).isNotEqualTo(first.reservationId)
        assertThat(rows(dayId(f))).hasSize(2)
    }

    @Test
    fun rejectedGuestHistoryDoesNotBreakRebookingAndAnotherRequesterCannotReplayIt() {
        val f = fixture(1, 2)
        val guest = guests.saveAndFlush(ReservationGuest(name = "Synthetic guest", normalizedPhoneNumber = "01000000000", phoneVerifiedAt = LocalDateTime.now(clock)))
        val first = service.reserveGuest(f.members[0].id!!, f.crew.id!!, f.date, guest.id, 1)
        // Simulate an earlier manager rejection without relying on the fixture's approval mode.
        jdbc.update("update reservations set status = 'REJECTED' where id = ?", first.reservationId)
        val second = service.reserveGuest(f.members[0].id!!, f.crew.id!!, f.date, guest.id, 1)
        assertThat(second.reservationId).isNotEqualTo(first.reservationId)
        assertThat(service.reserveGuest(f.members[0].id!!, f.crew.id!!, f.date, guest.id, 1).reservationId).isEqualTo(second.reservationId)
        assertThatThrownBy { service.reserveGuest(f.members[1].id!!, f.crew.id!!, f.date, guest.id, 1) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(rows(dayId(f))).hasSize(2)
    }
}
