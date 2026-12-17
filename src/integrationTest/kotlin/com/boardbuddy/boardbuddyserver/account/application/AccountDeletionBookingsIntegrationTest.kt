package com.boardbuddy.boardbuddyserver.account.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.StayCharge
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeKind
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayChargeRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/** Deleting an account keeps stay history and hands upcoming seats to the waitlist. */
@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false"])
class AccountDeletionBookingsIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("account_deletion_bookings")

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @Autowired lateinit var deletion: AccountDeletionService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var days: ReservationDayRepository
    @Autowired lateinit var bookings: ReservationBookingRepository
    @Autowired lateinit var guests: ReservationGuestRepository
    @Autowired lateinit var charges: StayChargeRepository
    @Autowired lateinit var jdbc: org.springframework.jdbc.core.JdbcTemplate

    private fun today() = LocalDate.now(ZoneId.of("Asia/Seoul"))

    private fun member(crew: CoreCrew): Account {
        val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
        memberships.saveAndFlush(
            CrewMembership(
                account = account, crew = crew, role = CrewRole.CREW_MEMBER,
                status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now().minusDays(10)
            )
        )
        return account
    }

    private fun charge(booking: ReservationBooking) = charges.saveAndFlush(
        StayCharge(
            chargeKind = StayChargeKind.STAY_USAGE_FEE, reservation = booking,
            amountKrw = 15000, paymentStatus = StayChargeStatus.UNPAID
        )
    )

    @Test
    fun deletionKeepsPastStaysAndGuestsButReleasesUpcomingSeatsToTheWaitlist() {
        val crew = crews.saveAndFlush(
            CoreCrew(
                name = "Deletion-${UUID.randomUUID()}", status = CrewStatus.ACTIVE, seasonHouseActive = true,
                dailyCapacity = 1, capacityLimited = true, reservationPeriodLimitDays = 30,
                crewPin = "1234", crewPinHash = "h"
            )
        )
        val leaver = member(crew)
        val waiter = member(crew)
        val house = crew.requireActiveSeasonHouse()

        val pastDay = days.saveAndFlush(ReservationDay(seasonHouse = house, reservationDate = today().minusDays(2)))
        val past = bookings.saveAndFlush(
            ReservationBooking(
                reservationDay = pastDay, bookingCrew = crew, participantAccount = leaver,
                requestedByAccount = leaver, status = ReservationStatus.CONFIRMED
            )
        )
        val pastCharge = charge(past)

        val futureDay = days.saveAndFlush(ReservationDay(seasonHouse = house, reservationDate = today().plusDays(3)))
        val upcoming = bookings.saveAndFlush(
            ReservationBooking(
                reservationDay = futureDay, bookingCrew = crew, participantAccount = leaver,
                requestedByAccount = leaver, status = ReservationStatus.CONFIRMED
            )
        )
        val upcomingCharge = charge(upcoming)
        val waiting = bookings.saveAndFlush(
            ReservationBooking(
                reservationDay = futureDay, bookingCrew = crew, participantAccount = waiter,
                requestedByAccount = waiter, status = ReservationStatus.WAITING, waitlistPosition = 1
            )
        )

        val guestDay = days.saveAndFlush(ReservationDay(seasonHouse = house, reservationDate = today().plusDays(4)))
        val guest = guests.saveAndFlush(
            ReservationGuest(
                name = "게스트", normalizedPhoneNumber = "+8210${System.nanoTime().toString().takeLast(8)}",
                phoneVerifiedAt = LocalDateTime.now()
            )
        )
        val guestStay = bookings.saveAndFlush(
            ReservationBooking(
                reservationDay = guestDay, bookingCrew = crew, guest = guest,
                requestedByAccount = leaver, status = ReservationStatus.CONFIRMED
            )
        )

        // Tonight's stay after its cancellation cutoff (the cutoff is the day before each stay).
        jdbc.update("UPDATE season_houses SET cancel_cutoff_day_offset = -1 WHERE id = ?", house.id)
        val tonightDay = days.saveAndFlush(ReservationDay(seasonHouse = house, reservationDate = today()))
        val tonight = bookings.saveAndFlush(
            ReservationBooking(
                reservationDay = tonightDay, bookingCrew = crew, participantAccount = leaver,
                requestedByAccount = leaver, status = ReservationStatus.CONFIRMED
            )
        )
        val tonightCharge = charge(tonight)

        deletion.deleteForFreshSignup(leaver.id!!)

        assertThat(bookings.findById(tonight.id!!).orElseThrow().status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(charges.findById(tonightCharge.id!!)).isPresent

        assertThat(bookings.findById(past.id!!).orElseThrow().status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(charges.findById(pastCharge.id!!)).isPresent
        assertThat(bookings.findById(upcoming.id!!).orElseThrow().status).isEqualTo(ReservationStatus.CANCELED)
        assertThat(charges.findById(upcomingCharge.id!!)).isEmpty
        assertThat(bookings.findById(waiting.id!!).orElseThrow().status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(bookings.findById(guestStay.id!!).orElseThrow().status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(accounts.findById(leaver.id!!).orElseThrow().status).isEqualTo(AccountStatus.DELETED)
    }

    @Test
    fun deletionAfterTonightsCutoffStillWithdrawsAWaitingBookingForTonight() {
        val crew = crews.saveAndFlush(
            CoreCrew(
                name = "Deletion-${UUID.randomUUID()}", status = CrewStatus.ACTIVE, seasonHouseActive = true,
                dailyCapacity = 1, capacityLimited = true, reservationPeriodLimitDays = 30,
                crewPin = "1234", crewPinHash = "h"
            )
        )
        val stayer = member(crew)
        val leaver = member(crew)
        val house = crew.requireActiveSeasonHouse()
        jdbc.update("UPDATE season_houses SET cancel_cutoff_day_offset = -1 WHERE id = ?", house.id)
        val tonightDay = days.saveAndFlush(ReservationDay(seasonHouse = house, reservationDate = today()))
        val confirmed = bookings.saveAndFlush(
            ReservationBooking(
                reservationDay = tonightDay, bookingCrew = crew, participantAccount = stayer,
                requestedByAccount = stayer, status = ReservationStatus.CONFIRMED
            )
        )
        val waiting = bookings.saveAndFlush(
            ReservationBooking(
                reservationDay = tonightDay, bookingCrew = crew, participantAccount = leaver,
                requestedByAccount = leaver, status = ReservationStatus.WAITING, waitlistPosition = 1
            )
        )

        deletion.deleteForFreshSignup(leaver.id!!)

        assertThat(bookings.findById(waiting.id!!).orElseThrow().status).isEqualTo(ReservationStatus.CANCELED)
        assertThat(bookings.findById(confirmed.id!!).orElseThrow().status).isEqualTo(ReservationStatus.CONFIRMED)
    }
}
