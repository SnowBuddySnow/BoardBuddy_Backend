package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.domain.CancelCutoffMode
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.domain.LateApplicationApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouse
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseCrew
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPass
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.support.TransactionTemplate
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// Staging turns RELEASE flags on by default, matching where this feature is first verified.
@SpringBootTest(properties = ["boardbuddy.feature-flags.environment=staging", "boardbuddy.background-jobs.enabled=false",
    "boardbuddy.features.season-house-reservations-enabled=true"])
class LateApplicationIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("late_application")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @Autowired lateinit var em: EntityManager
    @Autowired lateinit var tx: TransactionTemplate
    @Autowired lateinit var bookings: ReservationBookingService
    @Autowired lateinit var rows: ReservationBookingRepository
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var flags: FeatureFlags

    @AfterEach fun resetFlag() {
        jdbc.update("DELETE FROM feature_flags WHERE flag_key=?", ReleaseFlags.SEASON_LATE_APPLICATION)
        flags.cache.expire()
    }

    // Two days ahead so the stay is never today in either the JVM or the KST calendar.
    private val date = LocalDate.now(ZoneId.of("Asia/Seoul")).plusDays(2)

    private data class Fixture(val manager: Long, val crew: Long, val members: List<Long>, val partnerManager: Long, val partnerCrew: Long)

    /**
     * A house that is always open but whose booking period closed last week, shared with a partner
     * crew that holds an unused guarantee. Every date is therefore in the late phase.
     */
    private fun fixture(capacity: Int, mode: LateApplicationApprovalMode, members: Int, partnerGuarantee: Int = 0,
                        totalNights: Int? = null): Fixture = tx.execute {
        val house = SeasonHouse(name = "Late house", dailyCapacity = capacity, bookingWindowDays = 0, windowCountVersion = 2,
            cancelCutoffMode = CancelCutoffMode.BOOKING_PERIOD, cancelCutoffDayOfWeek = DayOfWeek.MONDAY,
            cancelCutoffTimeKst = LocalTime.MIDNIGHT, lateApplicationEnabled = true, lateApplicationApprovalMode = mode).also(em::persist)
        val (crew, partner) = (1..2).map {
            CoreCrew(name = "Late crew $it", status = CrewStatus.ACTIVE, crewPin = "1234", crewPinHash = "test-hash",
                createDefaultSeasonHouse = false).also(em::persist)
        }
        em.persist(SeasonHouseCrew(seasonHouse = house, crew = crew))
        em.persist(SeasonHouseCrew(seasonHouse = house, crew = partner, guaranteedCapacity = partnerGuarantee))
        fun join(c: CoreCrew, role: CrewRole): Long {
            val account = Account(status = AccountStatus.ACTIVE).also(em::persist)
            val membership = CrewMembership(account = account, crew = c, role = role, status = CrewMembershipStatus.ACTIVE,
                joinedAt = LocalDateTime.now()).also(em::persist)
            if (totalNights != null) em.persist(SeasonPass(membership = membership, name = "Test pass", startsOn = date.minusDays(1),
                endsOn = date.plusDays(30), totalNights = totalNights, updatedBy = account.id!!, updatedAt = LocalDateTime.now()))
            return account.id!!
        }
        val manager = join(crew, CrewRole.CREW_MANAGER)
        val ids = (1..members).map { join(crew, CrewRole.CREW_MEMBER) }
        val partnerManager = join(partner, CrewRole.CREW_MANAGER)
        em.flush()
        Fixture(manager, crew.id!!, ids, partnerManager, partner.id!!)
    }!!

    @Test fun `first come late applications ignore crew guarantees and are refused without a waitlist once seats run out`() {
        val f = fixture(capacity = 3, mode = LateApplicationApprovalMode.AUTO_APPROVE, members = 4, partnerGuarantee = 2)
        assertThat(bookings.listDayAvailability(f.members[0], f.crew, date, date).single().bookingMode).isEqualTo("LATE_AUTO")
        val confirmed = f.members.take(3).map { bookings.reserveMember(it, f.crew, date, 1) }
        assertThat(confirmed).allSatisfy { assertThat(it.status).isEqualTo(ReservationStatus.CONFIRMED) }
        assertThat(rows.findAllById(confirmed.map { it.reservationId!! })).allSatisfy { assertThat(it.lateApplication).isTrue() }

        val full = assertThrows<SeasonHouseConflictException> { bookings.reserveMember(f.members[3], f.crew, date, 1) }
        assertThat(full.code).isEqualTo("LATE_CAPACITY_FULL")
        assertThat(rows.findAllPersonalBookings(f.members[3])).isEmpty()
        val view = bookings.listDayAvailability(f.members[3], f.crew, date, date).single()
        assertThat(view.bookable).isFalse()
        assertThat(view.unavailableReason).isEqualTo("LATE_CAPACITY_FULL")
        // A retry of a booking that took the last seat replays instead of failing.
        assertThat(bookings.reserveMember(f.members[2], f.crew, date, 1).reservationId).isEqualTo(confirmed[2].reservationId)
        // Late applications do not reopen ordinary cancellation after the deadline.
        assertThrows<IllegalArgumentException> { bookings.cancelReservation(f.members[0], f.crew, confirmed[0].reservationId!!) }
    }

    @Test fun `a waiter promoted into the last seat stays confirmed when the late applicant is refused`() {
        val f = fixture(capacity = 2, mode = LateApplicationApprovalMode.AUTO_APPROVE, members = 3)
        bookings.reserveMember(f.members[0], f.crew, date, 1)
        val waiter = bookings.reserveMember(f.members[1], f.crew, date, 1).reservationId!!
        // A member left on the waitlist from the regular period, with one seat still free.
        jdbc.update("UPDATE reservations SET status='WAITING', waitlist_position=1, waiting_at=NOW(6), confirmed_at=NULL WHERE id=?", waiter)

        val full = assertThrows<SeasonHouseConflictException> { bookings.reserveMember(f.members[2], f.crew, date, 1) }
        assertThat(full.code).isEqualTo("LATE_CAPACITY_FULL")
        assertThat(rows.findById(waiter).get().status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(rows.findAllPersonalBookings(f.members[2])).isEmpty()
        assertThat(bookings.listDayAvailability(f.members[2], f.crew, date, date).single().unavailableReason).isEqualTo("LATE_CAPACITY_FULL")
    }

    @Test fun `review applications hold no seat, need an override when full, notify, and can be withdrawn`() {
        val f = fixture(capacity = 1, mode = LateApplicationApprovalMode.MANAGER_APPROVAL, members = 4)
        assertThat(bookings.listDayAvailability(f.members[0], f.crew, date, date).single().bookingMode).isEqualTo("LATE_REVIEW")
        val pending = f.members.map { bookings.reserveMember(it, f.crew, date, 1) }
        assertThat(pending).allSatisfy { assertThat(it.status).isEqualTo(ReservationStatus.PENDING_APPROVAL) }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_messages WHERE type='RESERVATION_APPROVAL_REQUESTED'", Long::class.java)).isGreaterThanOrEqualTo(4)

        assertThrows<ForbiddenException> { bookings.reviewReservation(f.partnerManager, f.partnerCrew, pending[0].reservationId!!, true) }
        assertThat(bookings.reviewReservation(f.manager, f.crew, pending[0].reservationId!!, true).status).isEqualTo(ReservationStatus.CONFIRMED)
        val full = assertThrows<SeasonHouseConflictException> { bookings.reviewReservation(f.manager, f.crew, pending[1].reservationId!!, true) }
        assertThat(full.code).isEqualTo("CAPACITY_OVERRIDE_REQUIRED")
        assertThat(rows.findById(pending[1].reservationId!!).get().status).isEqualTo(ReservationStatus.PENDING_APPROVAL)
        assertThat(bookings.reviewReservation(f.manager, f.crew, pending[1].reservationId!!, true, allowCapacityOverride = true).status)
            .isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(rows.findById(pending[1].reservationId!!).get().quotaOverridden).isTrue()

        assertThat(bookings.reviewReservation(f.manager, f.crew, pending[2].reservationId!!, false).status).isEqualTo(ReservationStatus.REJECTED)
        assertThat(rows.findAllByParticipantAccountIdAndStatusNotInOrderByReservationDayReservationDateAsc(f.members[2], ReservationStatus.INACTIVE)).isEmpty()
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM notification_messages WHERE type IN ('RESERVATION_APPROVED','RESERVATION_REJECTED')", Long::class.java)).isGreaterThanOrEqualTo(3)

        // The applicant may withdraw a request still under review even though cancellation is closed.
        assertThat(bookings.cancelReservation(f.members[3], f.crew, pending[3].reservationId!!).status).isEqualTo(ReservationStatus.CANCELED)
    }

    @Test fun `approval rechecks the member's season pass across pending dates`() {
        val f = fixture(capacity = 5, mode = LateApplicationApprovalMode.MANAGER_APPROVAL, members = 1, totalNights = 1)
        val member = f.members.single()
        val first = bookings.reserveMember(member, f.crew, date, 1)
        val second = bookings.reserveMember(member, f.crew, date.plusDays(1), 1)
        assertThat(bookings.listReservationDays(member, f.crew, date, date).single().bookingMode).isEqualTo("LATE_REVIEW")
        assertThat(bookings.reviewReservation(f.manager, f.crew, first.reservationId!!, true).status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(rows.findById(first.reservationId!!).get().memberSeasonPass).isNotNull()
        assertThrows<IllegalStateException> { bookings.reviewReservation(f.manager, f.crew, second.reservationId!!, true) }
        assertThat(rows.findById(second.reservationId!!).get().status).isEqualTo(ReservationStatus.PENDING_APPROVAL)
    }

    @Test fun `concurrent first come applications for the last seat confirm exactly one`() {
        val f = fixture(capacity = 1, mode = LateApplicationApprovalMode.AUTO_APPROVE, members = 6)
        val pool = Executors.newFixedThreadPool(f.members.size)
        try {
            val outcomes = pool.invokeAll(f.members.map { member ->
                Callable { runCatching { bookings.reserveMember(member, f.crew, date, 1).status } }
            }).map { it.get(60, TimeUnit.SECONDS) }
            assertThat(outcomes.count { it.getOrNull() == ReservationStatus.CONFIRMED }).isEqualTo(1)
            assertThat(outcomes.filter { it.isFailure }.map { (it.exceptionOrNull() as? SeasonHouseConflictException)?.code })
                .hasSize(5).containsOnly("LATE_CAPACITY_FULL")
        } finally {
            pool.shutdownNow()
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM reservations WHERE status='WAITING'", Long::class.java)).isZero()
    }

    @Test fun `turning the flag off closes late booking but keeps pending requests reviewable`() {
        val f = fixture(capacity = 2, mode = LateApplicationApprovalMode.MANAGER_APPROVAL, members = 2)
        val pending = bookings.reserveMember(f.members[0], f.crew, date, 1)
        jdbc.update("INSERT INTO feature_flags (flag_key,enabled) VALUES (?,false)", ReleaseFlags.SEASON_LATE_APPLICATION)
        flags.cache.expire()
        val closed = bookings.listDayAvailability(f.members[1], f.crew, date, date).single()
        assertThat(closed.bookable).isFalse()
        assertThat(closed.unavailableReason).isEqualTo("BOOKING_CLOSED")
        assertThrows<IllegalStateException> { bookings.reserveMember(f.members[1], f.crew, date, 1) }
        assertThat(bookings.reviewReservation(f.manager, f.crew, pending.reservationId!!, true).status).isEqualTo(ReservationStatus.CONFIRMED)
    }
}
