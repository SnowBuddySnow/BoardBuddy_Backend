package com.boardbuddy.boardbuddyserver.reservation.application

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
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPass
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayChargeRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/** Usage fees follow confirmation, and nights that already passed are never handed to a waiter. */
@SpringBootTest(properties = ["boardbuddy.background-jobs.enabled=false"])
class StayChargeTimingIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("stay_charge_timing")
        @JvmStatic @DynamicPropertySource fun database(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @Autowired lateinit var service: ReservationBookingService
    @Autowired lateinit var accounts: AccountRepository
    @Autowired lateinit var crews: CoreCrewRepository
    @Autowired lateinit var memberships: CrewMembershipRepository
    @Autowired lateinit var passes: SeasonPassRepository
    @Autowired lateinit var rows: ReservationBookingRepository
    @Autowired lateinit var charges: StayChargeRepository
    @Autowired lateinit var tx: TransactionTemplate
    @Autowired lateinit var jdbc: JdbcTemplate

    private val today: LocalDate get() = LocalDate.now(ZoneId.of("Asia/Seoul"))

    private data class Fixture(val crew: CoreCrew, val manager: Account, val first: Account, val second: Account, val date: LocalDate)

    private fun fixture(): Fixture = tx.execute {
        val crew = crews.saveAndFlush(
            CoreCrew(
                name = "Charge timing ${UUID.randomUUID()}", status = CrewStatus.ACTIVE,
                dailyCapacity = 1, capacityLimited = true, reservationPeriodLimitDays = 7,
                crewPin = "1234", crewPinHash = "test-only"
            )
        )
        fun join(role: CrewRole): Account {
            val account = accounts.saveAndFlush(Account(status = AccountStatus.ACTIVE))
            val membership = memberships.saveAndFlush(
                CrewMembership(
                    account = account, crew = crew, role = role,
                    status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.now().minusDays(20)
                )
            )
            passes.saveAndFlush(
                SeasonPass(
                    membership = membership, name = "Synthetic pass", startsOn = today.minusDays(10),
                    endsOn = today.plusDays(30), perNightFeeKrw = 5000,
                    updatedBy = account.id!!, updatedAt = LocalDateTime.now()
                )
            )
            return account
        }
        Fixture(crew, join(CrewRole.CREW_CAPTAIN), join(CrewRole.CREW_MEMBER), join(CrewRole.CREW_MEMBER), today.plusDays(2))
    }!!

    private fun reserve(f: Fixture, who: Account) = service.reserveMember(who.id!!, f.crew.id!!, f.date, stayPolicyVersion = 1)

    private fun chargeOf(reservationId: Long) = charges.findByReservationId(reservationId).orElse(null)

    @Test
    fun aWaiterOwesNothingUntilPromotedAndIsThenChargedUnderTheCurrentPass() {
        val f = fixture()
        val confirmed = reserve(f, f.first)
        val waiting = reserve(f, f.second)
        assertThat(confirmed.status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(waiting.status).isEqualTo(ReservationStatus.WAITING)
        assertThat(chargeOf(confirmed.reservationId!!)!!.amountKrw).isEqualTo(5000)
        assertThat(chargeOf(waiting.reservationId!!)).isNull()
        assertThat(charges.countUnpaidStayCharges(f.crew.id!!, null)).isEqualTo(1)

        // The waiter's pass is switched to pay-as-you-go while they wait.
        jdbc.update(
            "UPDATE member_season_passes p JOIN crew_memberships m ON m.id = p.membership_id SET p.pass_type = 'PAYG' WHERE m.account_id = ?",
            f.second.id
        )
        jdbc.update("UPDATE season_house_crews SET payg_per_night_fee_krw = 7000 WHERE crew_id = ?", f.crew.id)

        service.cancelReservation(f.first.id!!, f.crew.id!!, confirmed.reservationId!!)

        assertThat(rows.findById(waiting.reservationId!!).orElseThrow().status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(chargeOf(waiting.reservationId!!)!!.amountKrw).isEqualTo(7000)
        assertThat(chargeOf(confirmed.reservationId!!)).isNull()
        assertThat(charges.countUnpaidStayCharges(f.crew.id!!, null)).isEqualTo(1)
    }

    @Test
    fun aWaiterCanAlwaysWithdrawButAConfirmedStayKeepsTheCutoff() {
        val f = fixture()
        val confirmed = reserve(f, f.first)
        val waiting = reserve(f, f.second)
        // Move the cancellation cutoff to five days before the stay, so it has already passed.
        jdbc.update(
            "UPDATE season_houses h JOIN reservation_days d ON d.season_house_id = h.id SET h.cancel_cutoff_day_offset = -5 WHERE d.id = (SELECT reservation_day_id FROM reservations WHERE id = ?)",
            confirmed.reservationId
        )
        assertThatThrownBy { service.cancelReservation(f.first.id!!, f.crew.id!!, confirmed.reservationId!!) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(service.cancelReservation(f.second.id!!, f.crew.id!!, waiting.reservationId!!).status)
            .isEqualTo(ReservationStatus.CANCELED)
    }

    @Test
    fun aNightThatAlreadyPassedIsNeitherPromotedNorApproved() {
        val f = fixture()
        val confirmed = reserve(f, f.first)
        val waiting = reserve(f, f.second)
        jdbc.update(
            "UPDATE reservation_days SET reservation_date = ? WHERE id = (SELECT reservation_day_id FROM reservations WHERE id = ?)",
            today.minusDays(1), confirmed.reservationId
        )

        service.managerCancelReservation(f.manager.id!!, f.crew.id!!, confirmed.reservationId!!, "기록 정정")

        assertThat(rows.findById(confirmed.reservationId!!).orElseThrow().status).isEqualTo(ReservationStatus.CANCELED)
        assertThat(rows.findById(waiting.reservationId!!).orElseThrow().status).isEqualTo(ReservationStatus.WAITING)
        assertThat(chargeOf(waiting.reservationId!!)).isNull()
        assertThatThrownBy { service.approveWaitingBooking(f.manager.id!!, f.crew.id!!, waiting.reservationId!!, allowCapacityOverride = true) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThat(rows.findById(waiting.reservationId!!).orElseThrow().status).isEqualTo(ReservationStatus.WAITING)
    }
}
