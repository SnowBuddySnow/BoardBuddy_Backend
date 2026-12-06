package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationBookingService
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPass
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.server.ResponseStatusException
import java.time.LocalDate
import java.time.LocalDateTime

@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false", "boardbuddy.features.season-house-reservations-enabled=true"])
class SeasonHouseAdmissionIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("season_house_admission")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @Autowired lateinit var em: EntityManager
    @Autowired lateinit var tx: TransactionTemplate
    @Autowired lateinit var bookings: ReservationBookingService
    @Autowired lateinit var rows: ReservationBookingRepository

    @Test fun `rejected guest history never replays and repeated reapplications select the new active row`() {
        val date = LocalDate.now().plusDays(1)
        val (manager, crewId, guestId) = tx.execute {
            val account = Account(status = AccountStatus.ACTIVE).also(em::persist)
            val crew = CoreCrew(name = "Guest review fixture", status = CrewStatus.ACTIVE,
                crewPin = "1234", crewPinHash = "test-hash").also {
                it.requireActiveSeasonHouseLink().guestApprovalMode = GuestApprovalMode.INVITE_WITH_MANAGER_APPROVAL
                em.persist(it)
            }
            em.persist(CrewMembership(account = account, crew = crew, role = CrewRole.CREW_MANAGER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()))
            val guest = ReservationGuest(name = "Verified test guest", normalizedPhoneNumber = "01012345678",
                phoneVerifiedAt = LocalDateTime.now()).also(em::persist)
            em.flush()
            Triple(account.id!!, crew.id!!, guest.id!!)
        }!!
        var active = bookings.reserveGuest(manager, crewId, date, guestId, 1)
        assertThat(active.status).isEqualTo(ReservationStatus.PENDING_APPROVAL)
        repeat(2) {
            val rejectedId = active.reservationId!!
            bookings.reviewGuestReservation(manager, crewId, rejectedId, false)
            active = bookings.reserveGuest(manager, crewId, date, guestId, 1)
            assertThat(active.status).isEqualTo(ReservationStatus.PENDING_APPROVAL)
            assertThat(active.reservationId).isNotEqualTo(rejectedId)
            assertThat(bookings.reserveGuest(manager, crewId, date, guestId, 1).reservationId).isEqualTo(active.reservationId)
        }
        val history = rows.findAllPersonalBookings(manager).filter { it.guest?.id == guestId }
        assertThat(history.count { it.status == ReservationStatus.REJECTED }).isEqualTo(2)
        assertThat(history.count { it.isActive() }).isEqualTo(1)
    }

    @Test fun `partner crews share admission order while capacity waitlists and separate dates remain independent`() {
        val date = LocalDate.now().plusDays(1)
        val ids = tx.execute {
            val first = Account(status = AccountStatus.ACTIVE).also(em::persist)
            val second = Account(status = AccountStatus.ACTIVE).also(em::persist)
            val crews = (1..2).map { CoreCrew(name = "Admission crew $it", status = CrewStatus.ACTIVE, crewPin = "1234", crewPinHash = "test-hash", createDefaultSeasonHouse = false).also(em::persist) }
            val house = SeasonHouse(name = "One shared seat", dailyCapacity = 1, bookingWindowDays = 30).also(em::persist)
            crews.forEach { em.persist(SeasonHouseCrew(seasonHouse = house, crew = it)) }
            listOf(first, second).forEachIndexed { i, account ->
                val member = CrewMembership(account = account, crew = crews[i], role = CrewRole.CREW_MEMBER,
                    status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now()).also(em::persist)
                em.persist(SeasonPass(membership = member, name = "Unlimited test pass", startsOn = date.minusDays(1),
                    endsOn = date.plusDays(30), updatedBy = account.id!!, updatedAt = LocalDateTime.now()))
            }
            em.flush()
            listOf(first.id!!, second.id!!, crews[0].id!!, crews[1].id!!)
        }!!
        val (first, second, firstCrew, secondCrew) = ids
        val join = ApplicationAdmissionService.Action.JOIN
        val poll = ApplicationAdmissionService.Action.STATUS
        assertThat(bookings.admissionStatus(first, firstCrew, date, null, join).status).isEqualTo("ADMITTED")
        assertThat(bookings.admissionStatus(second, secondCrew, date, null, join).position).isEqualTo(2)
        assertThat(bookings.admissionStatus(second, secondCrew, date.plusDays(1), null, join).status).isEqualTo("ADMITTED")
        val blocked = assertThrows<ResponseStatusException> { bookings.reserveMember(second, secondCrew, date, 1) }
        assertThat(blocked.statusCode.value()).isEqualTo(429)
        val confirmed = bookings.reserveMember(first, firstCrew, date, 1)
        assertThat(confirmed.status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(bookings.admissionStatus(second, secondCrew, date, null, poll).status).isEqualTo("ADMITTED")
        val waiting = bookings.reserveMember(second, secondCrew, date, 1)
        assertThat(waiting.status).isEqualTo(ReservationStatus.WAITING)
        assertThat(waiting.waitlistPosition).isEqualTo(1)
        assertThat(bookings.reserveMember(second, secondCrew, date, 1).reservationId).isEqualTo(waiting.reservationId)
    }
}
