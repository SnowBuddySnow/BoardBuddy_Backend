package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.crew.application.CrewPermissionService
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository
import jakarta.annotation.Resource
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.notification.application.PushOutbox
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.ArrayList
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@DataJpaTest(
    properties = [
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:reservation-service;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1",
        "spring.jpa.properties.hibernate.jdbc.time_zone=UTC"
    ]
)
@Import(
    MemoHistory::class,
    ReservationBookingService::class,
    SeasonHouseService::class,
    ReservationCancellationService::class,
    StayUsageCharges::class,
    SeasonPassService::class,
    StayNotificationService::class,
    CrewPermissionService::class,
    ReservationBookingServiceTest.TransactionTemplateConfig::class,
    ReservationBookingServiceTest.FixedClockConfig::class
)
class ReservationBookingServiceTest {
    // Legacy service scenarios run with the new release OFF; HTTP tests cover explicit ON/OFF.
    @MockitoBean lateinit var flags: FeatureFlags
    @MockitoBean lateinit var push: PushOutbox


    @Resource
    private lateinit var reservationBookingService: ReservationBookingService

    @Resource
    private lateinit var accountRepository: AccountRepository

    @Resource
    private lateinit var crewRepository: CoreCrewRepository

    @Resource
    private lateinit var crewMembershipRepository: CrewMembershipRepository

    @Resource
    private lateinit var reservationDayRepository: ReservationDayRepository

    @Resource
    private lateinit var reservationGuestRepository: ReservationGuestRepository

    @Resource
    private lateinit var reservationBookingRepository: ReservationBookingRepository

    @Resource
    private lateinit var stayChargeRepository: com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayChargeRepository

    @Test
    fun exactWindowLengthAndNextOpeningAreReportedWithoutCreatingRows() {
        val crew = saveCrew(20, true, DayOfWeek.WEDNESDAY, LocalTime.of(10, 0), 2, 7)
        crew.reservationWindowDays = 1
        crewRepository.saveAndFlush(crew)
        val account = saveMember(crew)
        val date = LocalDate.of(2026, 6, 5)
        assertThat(reservationBookingService.getReservationDay(account.id!!, crew.id!!, date).bookable).isTrue()
        assertThat(reservationBookingService.getReservationDay(account.id!!, crew.id!!, date.plusDays(1)).bookable).isFalse()
        val future = reservationBookingService.getReservationDay(account.id!!, crew.id!!, date.plusWeeks(1))
        assertThat(future.bookable).isFalse()
        assertThat(future.opensAt).isEqualTo(LocalDateTime.of(2026, 6, 10, 10, 0))
        assertThatThrownBy { reservationBookingService.reserveMember(account.id!!, crew.id!!, date.plusWeeks(1), stayPolicyVersion = 1) }.isInstanceOf(IllegalStateException::class.java)
        crew.reservationWindowDays = 0
        crewRepository.saveAndFlush(crew)
        assertThat(reservationBookingService.getReservationDay(account.id!!, crew.id!!, date.plusMonths(4)).bookable).isTrue()
    }

    @Test
    fun seasonHouseGuestIsEnabledByDefaultAndRejectsGuestBookingsWhenDisabled() {
        val crew = saveCrew(5)
        assertThat(crew.seasonHouseGuestEnabled).isTrue()
        val member = saveMember(crew)
        val guest = saveGuest("Snow Guest", "01055556666")
        val date = LocalDate.of(2026, 6, 5)

        val allowed = reservationBookingService.reserveGuest(member.id!!, crew.id!!, date, guest.id!!, stayPolicyVersion = 1)
        assertThat(allowed.status).isEqualTo(ReservationStatus.CONFIRMED)

        crew.seasonHouseGuestEnabled = false
        crewRepository.saveAndFlush(crew)

        val nextDate = LocalDate.of(2026, 6, 6)
        assertThatThrownBy {
            reservationBookingService.reserveGuest(member.id!!, crew.id!!, nextDate, guest.id!!, stayPolicyVersion = 1)
        }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("게스트 예약이 비활성화")

        // Regular member reservations and canceling an existing guest reservation remain allowed.
        val memberBooking = reservationBookingService.reserveMember(member.id!!, crew.id!!, nextDate, stayPolicyVersion = 1)
        assertThat(memberBooking.status).isEqualTo(ReservationStatus.CONFIRMED)
        val canceled = reservationBookingService.cancelReservation(member.id!!, crew.id!!, allowed.reservationId!!)
        assertThat(canceled.status).isEqualTo(ReservationStatus.CANCELED)
    }

    @Test
    fun emptyDayCanBeReadWithoutCreatingRows() {
        val crew = saveCrew(2)
        val account = saveMember(crew)
        val date = LocalDate.of(2026, 6, 5)
        val before = reservationDayRepository.count()
        val view = reservationBookingService.getReservationDay(account.id!!, crew.id!!, date)
        assertThat(view.reservationDayId).isNull()
        assertThat(view.confirmedCount).isZero()
        assertThat(view.reservations).isEmpty()
        assertThat(reservationDayRepository.count()).isEqualTo(before)
    }

    @Test
    fun monthlyCountsExcludeOtherMonthsAndOtherCrews() {
        val crew = saveCrew(2)
        val account = saveMember(crew)
        reservationBookingService.reserveMember(account.id!!, crew.id!!, LocalDate.of(2026, 6, 5), stayPolicyVersion = 1)
        val nextMonth = reservationDayRepository.saveAndFlush(ReservationDay(seasonHouse = crew.requireActiveSeasonHouse(), reservationDate = LocalDate.of(2026, 7, 5)))
        reservationBookingRepository.saveAndFlush(com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking(
            reservationDay = nextMonth, bookingCrew = crew, participantAccount = account, requestedByAccount = account, status = ReservationStatus.CONFIRMED))
        val otherCrew = saveCrew(2)
        val otherAccount = saveMember(otherCrew)
        reservationBookingService.reserveMember(otherAccount.id!!, otherCrew.id!!, LocalDate.of(2026, 6, 5), stayPolicyVersion = 1)
        val counts = reservationBookingRepository.countCalendarBookingsBySeasonHouse(crew.requireActiveSeasonHouse().id!!, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 7, 1), ReservationStatus.CONFIRMED)
        assertThat(counts).hasSize(1)
        assertThat(counts.single().confirmedCount).isEqualTo(1)
        assertThat(reservationBookingRepository.findOwnCalendarBookingsBySeasonHouse(crew.requireActiveSeasonHouse().id!!, account.id!!, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 7, 1), ReservationStatus.INACTIVE)).hasSize(1)
        assertThat(reservationBookingRepository.findOwnCalendarBookingsBySeasonHouse(crew.requireActiveSeasonHouse().id!!, otherAccount.id!!, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 7, 1), ReservationStatus.INACTIVE)).isEmpty()
    }

    @Test
    fun openingPolicyAcceptsCurrentWindowAndRejectsBeforeOrOutsideWindow() {
        val crew = saveCrew(20, true, DayOfWeek.WEDNESDAY, LocalTime.of(10, 0), 2, 7)
        val account = saveMember(crew)
        val earliestOpenDate = LocalDate.of(2026, 6, 5)

        val result = reservationBookingService.reserveMember(account.id!!, crew.id!!, earliestOpenDate, stayPolicyVersion = 1)

        assertThat(result.status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThatThrownBy { reservationBookingService.reserveMember(saveMember(crew).id!!, crew.id!!, earliestOpenDate.minusDays(1), stayPolicyVersion = 1) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("before the current reservation window")
        assertThatThrownBy { reservationBookingService.reserveMember(saveMember(crew).id!!, crew.id!!, earliestOpenDate.plusDays(8), stayPolicyVersion = 1) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("outside the current reservation window")
    }

    @Test
    fun legacyCrewWithoutOpeningPolicyAllowsCurrentPeriodWindow() {
        val crew = saveCrew(20)
        val account = saveMember(crew)

        val result = reservationBookingService.reserveMember(
            account.id!!,
            crew.id!!,
            LocalDate.now(FIXED_CLOCK).plusDays(7), stayPolicyVersion = 1)

        assertThat(result.status).isEqualTo(ReservationStatus.CONFIRMED)
    }

    @Test
    fun inactiveSeasonHouseRejectsNewReservations() {
        val crew = crewRepository.saveAndFlush(
            CoreCrew(
                name = "Closed Season House " + SEQUENCE.incrementAndGet(),
                status = CrewStatus.ACTIVE,
                seasonHouseActive = false,
                dailyCapacity = 20,
                capacityLimited = true,
                reservationPeriodLimitDays = 7,
                crewPin = "1234",
                crewPinHash = "hashed-pin"
            )
        )
        val account = saveMember(crew)

        assertThatThrownBy {
            reservationBookingService.reserveMember(
                account.id!!,
                crew.id!!,
                LocalDate.now(FIXED_CLOCK).plusDays(1), stayPolicyVersion = 1)
        }.isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("Season house is not active")
    }

    @Test
    fun confirmedUntilCapacityThenWaitingWithDeterministicPositions() {
        val crew = saveCrew(2)
        val reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3)
        val first = saveMember(crew)
        val second = saveMember(crew)
        val third = saveMember(crew)
        val fourth = saveMember(crew)

        assertThat(reservationBookingService.reserveMember(first.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1).status)
            .isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(reservationBookingService.reserveMember(second.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1).status)
            .isEqualTo(ReservationStatus.CONFIRMED)
        val thirdResult = reservationBookingService.reserveMember(third.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)
        val fourthResult = reservationBookingService.reserveMember(fourth.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)

        assertThat(thirdResult.status).isEqualTo(ReservationStatus.WAITING)
        assertThat(thirdResult.waitlistPosition).isEqualTo(1)
        assertThat(fourthResult.status).isEqualTo(ReservationStatus.WAITING)
        assertThat(fourthResult.waitlistPosition).isEqualTo(2)
    }

    @Test
    fun unlimitedCapacityDaysConfirmDirectly() {
        val crew = saveCrew(1, false, null, null, null, 7)
        val reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3)

        val first = reservationBookingService.reserveMember(saveMember(crew).id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)
        val second = reservationBookingService.reserveMember(saveMember(crew).id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)

        assertThat(first.status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(second.status).isEqualTo(ReservationStatus.CONFIRMED)
    }

    @Test
    fun duplicateActiveReservationReturnsSameBookingAndCanceledReservationCanBeRebooked() {
        val crew = saveCrew(20)
        val account = saveMember(crew)
        val reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3)
        val first = reservationBookingService.reserveMember(account.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)

        val retry = reservationBookingService.reserveMember(account.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)
        assertThat(retry.reservationId).isEqualTo(first.reservationId)
        assertThat(retry.status).isEqualTo(first.status)

        reservationBookingService.cancelReservation(account.id!!, crew.id!!, first.reservationId!!)
        val second = reservationBookingService.reserveMember(account.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)

        assertThat(second.status).isEqualTo(ReservationStatus.CONFIRMED)
        assertThat(second.reservationId).isNotEqualTo(first.reservationId)
    }

    @Test
    fun cancelingConfirmedReservationPromotesNextWaitingEntry() {
        val crew = saveCrew(1)
        val reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3)
        val confirmed = saveMember(crew)
        val waiting = saveMember(crew)
        val confirmedResult = reservationBookingService.reserveMember(confirmed.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)
        val waitingResult = reservationBookingService.reserveMember(waiting.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)

        reservationBookingService.cancelReservation(confirmed.id!!, crew.id!!, confirmedResult.reservationId!!)

        val view = reservationBookingService.getReservationDay(confirmed.id!!, crew.id!!, reservationDate)
        assertThat(view.confirmedCount).isEqualTo(1)
        assertThat(view.waitingCount).isZero()
        assertThat(view.reservations).anySatisfy { reservation ->
            assertThat(reservation.reservationId).isEqualTo(waitingResult.reservationId)
            assertThat(reservation.status).isEqualTo(ReservationStatus.CONFIRMED)
            assertThat(reservation.waitlistPosition).isNull()
        }
    }

    @Test
    fun cancelingWaitingReservationDoesNotAffectConfirmedCount() {
        val crew = saveCrew(1)
        val reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3)
        val confirmed = saveMember(crew)
        val waiting = saveMember(crew)
        reservationBookingService.reserveMember(confirmed.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)
        val waitingResult = reservationBookingService.reserveMember(waiting.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)

        reservationBookingService.cancelReservation(waiting.id!!, crew.id!!, waitingResult.reservationId!!)

        val view = reservationBookingService.getReservationDay(confirmed.id!!, crew.id!!, reservationDate)
        assertThat(view.confirmedCount).isEqualTo(1)
        assertThat(view.waitingCount).isZero()
    }

    @Test
    fun guestDuplicateBehaviorUsesGuestIdentitySeparatelyFromRequester() {
        val crew = saveCrew(20)
        val requester = saveMember(crew)
        val guest = saveGuest("Guest A", "010-0000-0001")
        val reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3)
        val first = reservationBookingService.reserveGuest(
            requester.id!!,
            crew.id!!,
            reservationDate,
            guest.id, stayPolicyVersion = 1)

        assertThat(first.status).isEqualTo(ReservationStatus.CONFIRMED)
        val retry = reservationBookingService.reserveGuest(requester.id!!, crew.id!!, reservationDate, guest.id, stayPolicyVersion = 1)
        assertThat(retry.reservationId).isEqualTo(first.reservationId)
        // Another requester cannot obtain this existing booking by guessing the guest ID.
        val otherRequester = saveMember(crew)
        assertThatThrownBy { reservationBookingService.reserveGuest(otherRequester.id!!, crew.id!!, reservationDate, guest.id, stayPolicyVersion = 1) }
            .isInstanceOf(IllegalStateException::class.java).hasMessageContaining("Guest already has a reservation")
        val memberBooking = reservationBookingService.reserveMember(requester.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)
        assertThat(memberBooking.reservationId).isNotEqualTo(first.reservationId)
    }

    @Test
    fun listAndPrepareReservationDaysExposeConfirmedAndWaitingState() {
        val crew = saveCrew(1)
        val account = saveMember(crew)
        val from = LocalDate.now(FIXED_CLOCK).plusDays(3)
        val to = from.plusDays(1)

        val prepared = reservationBookingService.prepareReservationDays(account.id!!, crew.id!!, from, to)
        reservationBookingService.reserveMember(account.id!!, crew.id!!, from, stayPolicyVersion = 1)
        reservationBookingService.reserveMember(saveMember(crew).id!!, crew.id!!, from, stayPolicyVersion = 1)
        val listed = reservationBookingService.listReservationDays(account.id!!, crew.id!!, from, to)

        assertThat(prepared).hasSize(2)
        assertThat(listed).hasSize(2)
        assertThat(listed[0].confirmedCount).isEqualTo(1)
        assertThat(listed[0].waitingCount).isEqualTo(1)
    }

    @Test
    fun reservationManagementDetailsAreNullableAndVisibleOnlyToManagers() {
        val crew = saveCrew(20)
        val member = saveMember(crew)
        val manager = saveMember(crew, CrewRole.CREW_MANAGER)
        val reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(3)
        val guest = reservationGuestRepository.save(
            ReservationGuest(
                name = "테스트 게스트",
                normalizedPhoneNumber = "+821000000000",
                phoneVerifiedAt = LocalDateTime.now(FIXED_CLOCK)
            )
        )
        val result = reservationBookingService.reserveGuest(member.id!!, crew.id!!, reservationDate, guest.id!!, stayPolicyVersion = 1)
        // Nothing to collect yet, so there is no payment to confirm until a fee is set.
        assertThatThrownBy {
            reservationBookingService.updateReservationManagementDetails(manager.id!!, crew.id!!, result.reservationId!!, PaymentStatus.PAID, null)
        }.isInstanceOf(IllegalArgumentException::class.java)
        val booking = reservationBookingRepository.findById(result.reservationId!!).orElseThrow()
        stayChargeRepository.save(com.boardbuddy.boardbuddyserver.reservation.domain.StayCharge(
            chargeKind = com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeKind.STAY_USAGE_FEE,
            reservation = booking, amountKrw = 15000))

        val (updated, updatedPayment) = reservationBookingService.updateReservationManagementDetails(
            manager.id!!, crew.id!!, result.reservationId!!, PaymentStatus.PAID, "입금 확인"
        )

        assertThat(updatedPayment).isEqualTo(PaymentStatus.PAID)
        assertThat(updated.managerMemo).isEqualTo("입금 확인")
        val managerView = reservationBookingService.getReservationDay(manager.id!!, crew.id!!, reservationDate)
        assertThat(managerView.canManageReservations).isTrue()
        val managerReservation = managerView.reservations.single()
        assertThat(managerReservation.paymentStatus).isEqualTo(PaymentStatus.PAID)
        assertThat(managerReservation.managerMemo).isEqualTo("입금 확인")

        val memberView = reservationBookingService.getReservationDay(member.id!!, crew.id!!, reservationDate)
        assertThat(memberView.canManageReservations).isFalse()
        val memberReservation = memberView.reservations.single()
        assertThat(memberReservation.paymentStatus).isNull()
        assertThat(memberReservation.managerMemo).isNull()
        assertThatThrownBy {
            reservationBookingService.updateReservationManagementDetails(
                member.id!!, crew.id!!, result.reservationId!!, PaymentStatus.UNPAID, null
            )
        }.isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("crew manager role")

        reservationBookingService.updateReservationManagementDetails(manager.id!!, crew.id!!, result.reservationId!!, null, null)
        val cleared = reservationBookingRepository.findById(result.reservationId!!).orElseThrow()
        assertThat(cleared.managerMemo).isNull()
        // A member stay without a pass fee is nothing to collect: a memo still saves, a payment does not.
        val own = reservationBookingService.reserveMember(member.id!!, crew.id!!, reservationDate.plusDays(1), stayPolicyVersion = 1)
        val (memoOnly, noPayment) = reservationBookingService.updateReservationManagementDetails(manager.id!!, crew.id!!, own.reservationId!!, null, "부원 이용 확인")
        assertThat(memoOnly.managerMemo).isEqualTo("부원 이용 확인")
        assertThat(noPayment).isNull()
        assertThatThrownBy {
            reservationBookingService.updateReservationManagementDetails(manager.id!!, crew.id!!, own.reservationId!!, PaymentStatus.PAID, null)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun concurrentMemberReservationsUseOptimisticLockingWithoutOversellingCapacity() {
        val requestCount = 80
        val capacity = 20
        val reservationDate = LocalDate.now(FIXED_CLOCK).plusDays(5)
        val crew = saveCrew(capacity)
        reservationDayRepository.saveAndFlush(
            ReservationDay(
                seasonHouse = crew.requireActiveSeasonHouse(),
                reservationDate = reservationDate
            )
        )

        val accounts = ArrayList<Account>()
        for (i in 0 until requestCount) {
            accounts.add(saveMember(crew))
        }

        val ready = CountDownLatch(requestCount)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(requestCount)
        val calls = accounts.map { account ->
            Callable<ReservationBookingResult> {
                ready.countDown()
                start.await(5, TimeUnit.SECONDS)
                reservationBookingService.reserveMember(account.id!!, crew.id!!, reservationDate, stayPolicyVersion = 1)
            }
        }

        val futures: List<Future<ReservationBookingResult>> = calls.map { executor.submit(it) }
        assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
        start.countDown()

        val results = ArrayList<ReservationBookingResult>()
        for (future in futures) {
            results.add(future.get(30, TimeUnit.SECONDS))
        }
        executor.shutdown()
        assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue()

        val reloaded = reservationDayRepository.findBySeasonHouseAndReservationDate(crew.requireActiveSeasonHouse(), reservationDate).orElseThrow()
        val confirmed = reloaded.bookings.count { it.status == ReservationStatus.CONFIRMED }
        val waiting = reloaded.bookings.count { it.status == ReservationStatus.WAITING }

        assertThat(results).hasSize(requestCount)
        assertThat(confirmed).isEqualTo(capacity)
        assertThat(waiting).isEqualTo(requestCount - capacity)
    }

    private fun saveCrew(dailyCapacity: Int): CoreCrew {
        return saveCrew(dailyCapacity, true, null, null, null, 7)
    }

    private fun saveCrew(
        dailyCapacity: Int,
        capacityLimited: Boolean,
        reservationOpenDay: DayOfWeek?,
        reservationOpenTime: LocalTime?,
        reservationOpenOffsetDays: Int?,
        reservationPeriodLimitDays: Int
    ): CoreCrew {
        return crewRepository.saveAndFlush(
            CoreCrew(
                name = "Snow Club " + SEQUENCE.incrementAndGet(),
                status = CrewStatus.ACTIVE,
                reservationOpenDay = reservationOpenDay,
                reservationOpenTime = reservationOpenTime,
                reservationOpenOffsetDays = reservationOpenOffsetDays,
                dailyCapacity = dailyCapacity,
                capacityLimited = capacityLimited,
                reservationPeriodLimitDays = reservationPeriodLimitDays,
                crewPin = "1234",
                crewPinHash = "hashed-pin"
            )
        )
    }

    private fun saveMember(crew: CoreCrew): Account {
        return saveMember(crew, CrewRole.CREW_MEMBER)
    }

    private fun saveMember(crew: CoreCrew, role: CrewRole): Account {
        val account = accountRepository.saveAndFlush(
            Account(
                status = AccountStatus.ACTIVE
            )
        )
        crewMembershipRepository.saveAndFlush(
            CrewMembership(
                account = account,
                crew = crew,
                role = role,
                status = CrewMembershipStatus.ACTIVE,
                joinedAt = LocalDateTime.now(FIXED_CLOCK)
            )
        )
        return account
    }

    private fun saveGuest(name: String, phoneNumber: String): ReservationGuest {
        val seq = SEQUENCE.incrementAndGet()
        val suffix = String.format("%04d", seq % 10000)
        return reservationGuestRepository.saveAndFlush(
            ReservationGuest(
                name = "$name $seq",
                normalizedPhoneNumber = "+8210${suffix}${suffix}",
                phoneVerifiedAt = LocalDateTime.now(FIXED_CLOCK)
            )
        )
    }

    @TestConfiguration
    class TransactionTemplateConfig {

        @Bean
        fun transactionTemplate(transactionManager: PlatformTransactionManager): TransactionTemplate {
            return TransactionTemplate(transactionManager)
        }
    }

    @TestConfiguration
    class FixedClockConfig {

        @Bean
        fun clock(): Clock {
            return FIXED_CLOCK
        }
    }

    companion object {
        private val SEQUENCE = AtomicInteger()
        private val ZONE = ZoneId.of("Asia/Seoul")
        private val FIXED_CLOCK: Clock = Clock.fixed(
            Instant.parse("2026-06-03T03:00:00Z"),
            ZONE
        )
    }
}
