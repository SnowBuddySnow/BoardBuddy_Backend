package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.application.CrewService
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.*
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.hibernate.SessionFactory
import java.time.Clock
import java.time.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false", "spring.jpa.properties.hibernate.generate_statistics=true"])
class SeasonCalendarIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("season_calendar")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var days: ReservationDayRepository
    @Autowired lateinit var bookings: ReservationBookingRepository
    @Autowired lateinit var houses: SeasonHouseService
    @Autowired lateinit var crewService: CrewService
    @Autowired lateinit var service: ReservationBookingService
    @Autowired lateinit var emf: EntityManagerFactory
    // The application clock (Asia/Seoul). Stay dates must follow it: the member cancel cutoff is
    // 04:00 KST on the stay date, so a UTC-based "tomorrow" is already past it from 19:00 UTC.
    @Autowired lateinit var clock: Clock
    private fun tomorrow(): LocalDate = LocalDate.now(clock).plusDays(1)

    private fun member(crew: CoreCrew): Account {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        memberships.saveAndFlush(CrewMembership(account = account, crew = crew, role = CrewRole.CREW_MEMBER, status = CrewMembershipStatus.ACTIVE, joinedAt = java.time.LocalDateTime.now()))
        return account
    }

    @Test
    fun teachingIsCrewOptInAndOnlyConfirmedOwnerCanChangeIt() {
        val crew = crews.saveAndFlush(CoreCrew(name = "Teaching opt in", status = CrewStatus.ACTIVE, dailyCapacity = 2, capacityLimited = true, reservationPeriodLimitDays = 7, crewPin = "1234", crewPinHash = "test-hash"))
        val account = member(crew)
        val other = member(crew)
        val date = tomorrow()
        val result = service.reserveMember(account.id!!, crew.id!!, date, stayPolicyVersion = 1)
        assertThatThrownBy { service.updateTeachingRequest(account.id!!, crew.id!!, result.reservationId!!, true) }.isInstanceOf(IllegalStateException::class.java)
        val settings = CrewService.UpdateCrewCommand(null, null, null, null, null, null, null, null, null, teachingEnabled = true)
        assertThatThrownBy { crewService.update(account.id!!, crew.id!!, settings) }.isInstanceOf(RuntimeException::class.java)
        val membership = memberships.findByAccountAndCrewAndStatus(account, crew, CrewMembershipStatus.ACTIVE).orElseThrow()
        membership.role = CrewRole.CREW_CAPTAIN
        memberships.saveAndFlush(membership)
        val houseId = houses.requireActiveLinkForCrew(crew.id!!).seasonHouse.id!!
        houses.updateCrewLink(account.id!!, houseId, crew.id!!, SeasonHouseService.UpdateHouseCrewLinkCommand(teachingEnabled = true))
        assertThat(crewService.getCrew(account.id!!, crew.id!!).teachingEnabled).isTrue()
        service.updateTeachingRequest(account.id!!, crew.id!!, result.reservationId!!, true)
        assertThatThrownBy { service.updateTeachingRequest(other.id!!, crew.id!!, result.reservationId!!, false) }.isInstanceOf(IllegalStateException::class.java)
        val detail = service.getReservationDay(account.id!!, crew.id!!, date)
        assertThat(detail.reservations.single().teachingRequested).isTrue()
        assertThat(detail.reservations.single().memberRole).isEqualTo("CREW_CAPTAIN")
        houses.updateCrewLink(account.id!!, houseId, crew.id!!, SeasonHouseService.UpdateHouseCrewLinkCommand(teachingEnabled = false))
        service.updateTeachingRequest(account.id!!, crew.id!!, result.reservationId!!, false)
        assertThat(service.getReservationDay(account.id!!, crew.id!!, date).reservations.single().teachingRequested).isFalse()
    }

    @Test
    fun monthlyReadsAggregateInMysqlWithoutHydratingReservationHistory() {
        val crew = crews.saveAndFlush(CoreCrew(name = "Calendar query fixture", status = CrewStatus.ACTIVE, dailyCapacity = 2, capacityLimited = true, reservationPeriodLimitDays = 7, crewPin = "1234", crewPinHash = "test-hash"))
        val account = member(crew)
        // 120 historical days plus a selected-month confirmed/waiting/canceled mix.
        val start = LocalDate.of(2020, 1, 1)
        val house = crew.requireActiveSeasonHouse()
        repeat(120) { offset ->
            val day = days.saveAndFlush(ReservationDay(seasonHouse = house, reservationDate = start.plusDays(offset.toLong())))
            bookings.saveAndFlush(ReservationBooking(reservationDay = day, bookingCrew = crew, participantAccount = account, requestedByAccount = account, status = ReservationStatus.CONFIRMED))
        }
        val date = LocalDate.of(2026, 11, 15)
        val day = days.saveAndFlush(ReservationDay(seasonHouse = house, reservationDate = date))
        bookings.saveAndFlush(ReservationBooking(reservationDay = day, bookingCrew = crew, participantAccount = account, requestedByAccount = account, status = ReservationStatus.CONFIRMED))
        val waiting = member(crew)
        bookings.saveAndFlush(ReservationBooking(reservationDay = day, bookingCrew = crew, participantAccount = waiting, requestedByAccount = waiting, status = ReservationStatus.WAITING, waitlistPosition = 1))
        bookings.saveAndFlush(ReservationBooking(reservationDay = day, bookingCrew = crew, participantAccount = account, requestedByAccount = account, status = ReservationStatus.CANCELED))
        val statistics = emf.unwrap(SessionFactory::class.java).statistics
        statistics.clear()
        val view = crewService.calendar(account.id!!, crew.id!!, date, false)
        assertThat(view.calendar.map { it.date }).containsExactly(date)
        assertThat(view.my_reservations).isEmpty()
        assertThat(statistics.getEntityStatistics(ReservationBooking::class.java.name).loadCount).isZero()
        assertThat(crewService.calendar(account.id!!, crew.id!!, date, true).my_reservations).hasSize(1)
        val executor = Executors.newFixedThreadPool(8)
        try {
            val results = (1..100).map { executor.submit<Int> { crewService.calendar(account.id!!, crew.id!!, date, false).calendar.size } }
            results.forEach { assertThat(it.get(30, TimeUnit.SECONDS)).isEqualTo(1) }
        } finally { executor.shutdownNow() }
        assertThat(service.getReservationDay(account.id!!, crew.id!!, date.plusDays(1)).reservations).isEmpty()
        assertThat(days.findBySeasonHouseAndReservationDate(house, date.plusDays(1))).isEmpty()
    }

    @Test
    fun simultaneousMysqlApplicationsPreserveCapacityAndPromoteFirstWaitingMember() {
        val crew = crews.saveAndFlush(CoreCrew(name = "Concurrent booking fixture", status = CrewStatus.ACTIVE, dailyCapacity = 2, capacityLimited = true, reservationPeriodLimitDays = 7, crewPin = "1234", crewPinHash = "test-hash"))
        val members = (1..10).map { member(crew) }
        val date = tomorrow()
        val executor = Executors.newFixedThreadPool(10)
        val gate = java.util.concurrent.CountDownLatch(1)
        try {
            val futures = members.map { account -> executor.submit<ReservationBookingResult> { gate.await(); service.reserveMember(account.id!!, crew.id!!, date, stayPolicyVersion = 1) } }
            gate.countDown()
            val results = futures.map { it.get(60, TimeUnit.SECONDS) }
            assertThat(results.count { it.status == ReservationStatus.CONFIRMED }).isEqualTo(2)
            assertThat(results.count { it.status == ReservationStatus.WAITING }).isEqualTo(8)
            assertThat(results.filter { it.status == ReservationStatus.WAITING }.map { it.waitlistPosition }.sortedBy { it }).containsExactlyElementsOf((1..8).toList())
            val retry = service.reserveMember(members.first().id!!, crew.id!!, date, stayPolicyVersion = 1)
            assertThat(retry.reservationId).isEqualTo(results.first().reservationId)
            assertThat(retry.waitlistPosition).isEqualTo(results.first().waitlistPosition)
            val detail = service.getReservationDay(members.first().id!!, crew.id!!, date)
            val firstWaiting = detail.reservations.first { it.waitlistPosition == 1 }
            val confirmed = detail.reservations.first { it.status == ReservationStatus.CONFIRMED }
            service.cancelReservation(confirmed.participantAccountId!!, crew.id!!, confirmed.reservationId!!)
            val updated = service.getReservationDay(members.first().id!!, crew.id!!, date)
            assertThat(updated.confirmedCount).isEqualTo(2)
            assertThat(updated.reservations.first { it.reservationId == firstWaiting.reservationId }.status).isEqualTo(ReservationStatus.CONFIRMED)
        } finally { executor.shutdownNow() }
    }
}
