package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPass
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.SeasonPassRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class SeasonPassServiceTest {

    @Mock lateinit var memberships: CrewMembershipRepository
    @Mock lateinit var passes: SeasonPassRepository
    @Mock lateinit var bookings: ReservationBookingRepository
    @Mock lateinit var audit: ManagerActionLogRepository
    @Mock lateinit var days: com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
    @Mock lateinit var accounts: AccountRepository
    @Mock lateinit var houseCrews: com.boardbuddy.boardbuddyserver.crew.infrastructure.SeasonHouseCrewRepository

    private val fixedClock = Clock.fixed(Instant.parse("2026-11-20T03:00:00Z"), ZoneOffset.UTC)
    private lateinit var service: SeasonPassService

    private fun crew(id: Long = 5L) = CoreCrew(
        id = id,
        name = "Season Crew",
        status = CrewStatus.ACTIVE,
        dailyCapacity = 20,
        capacityLimited = true,
        reservationPeriodLimitDays = 14,
        crewPinHash = "hash",
        crewPin = "1234"
    )

    private fun membership(id: Long, crew: CoreCrew, account: Account, role: CrewRole, managerAccess: Boolean = false) =
        CrewMembership(
            id = id,
            crew = crew,
            account = account,
            role = role,
            managerAccess = managerAccess,
            status = CrewMembershipStatus.ACTIVE,
            joinedAt = LocalDateTime.of(2026, 10, 1, 9, 0)
        )

    @BeforeEach
    fun setUp() {
        service = SeasonPassService(memberships, passes, bookings, audit, accounts, fixedClock, days, houseCrews)
    }

    @Test
    fun canConfirmAllowsUnregisteredMembersAndEnforcesPassWindowAndQuota() {
        val crew = crew()
        val member = Account(id = 11L, status = AccountStatus.ACTIVE)
        val memberShip = membership(100L, crew, member, CrewRole.CREW_MEMBER)
        whenever(memberships.lockActiveMember(5L, 11L)).thenReturn(Optional.of(memberShip))

        // No registered pass -> allowed by default
        whenever(passes.findAllByMembershipIdOrderByStartsOnDesc(100L)).thenReturn(emptyList())
        assertThat(service.canConfirm(5L, 11L, LocalDate.of(2026, 12, 1))).isTrue()

        // Registered pass with 3 nights quota
        val pass = SeasonPass(
            id = 1L,
            membership = memberShip,
            name = "3박권",
            startsOn = LocalDate.of(2026, 10, 1),
            endsOn = LocalDate.of(2027, 5, 31),
            totalNights = 3,
            updatedBy = 1L,
            updatedAt = LocalDateTime.now(fixedClock)
        )
        whenever(passes.findAllByMembershipIdOrderByStartsOnDesc(100L)).thenReturn(listOf(pass))

        // Outside pass window -> false
        assertThat(service.canConfirm(5L, 11L, LocalDate.of(2027, 6, 1))).isFalse()

        // Under quota -> true, at quota -> false, over quota -> false
        whenever(bookings.countPassCommitted(5L, 11L, pass.startsOn, pass.endsOn)).thenReturn(2L)
        assertThat(service.canConfirm(5L, 11L, LocalDate.of(2026, 12, 15))).isTrue()

        whenever(bookings.countPassCommitted(5L, 11L, pass.startsOn, pass.endsOn)).thenReturn(3L)
        assertThat(service.canConfirm(5L, 11L, LocalDate.of(2026, 12, 15))).isFalse()

        whenever(bookings.countPassCommitted(5L, 11L, pass.startsOn, pass.endsOn)).thenReturn(5L)
        assertThat(service.canConfirm(5L, 11L, LocalDate.of(2026, 12, 15))).isFalse()
    }

    @Test
    fun updateAssignsAutomaticSeasonPeriodAfterExpiredLegacyPassAndAllowsLowerQuotaThanCommitted() {
        val crew = crew()
        val manager = Account(id = 1L, status = AccountStatus.ACTIVE)
        val member = Account(id = 11L, status = AccountStatus.ACTIVE)
        val managerMembership = membership(10L, crew, manager, CrewRole.CREW_CAPTAIN, managerAccess = true)
        val memberMembership = membership(100L, crew, member, CrewRole.CREW_MEMBER)

        val expiredLegacyPass = SeasonPass(
            id = 50L,
            membership = memberMembership,
            name = "얼리버드",
            startsOn = LocalDate.of(2026, 10, 1),
            endsOn = LocalDate.of(2026, 11, 10),
            totalNights = 2,
            updatedBy = 1L,
            updatedAt = LocalDateTime.of(2026, 10, 1, 9, 0)
        )

        whenever(memberships.findAllByAccountIdAndStatus(1L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(managerMembership))
        whenever(memberships.findAllByAccountIdAndStatus(11L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(memberMembership))
        whenever(memberships.lockActiveMember(5L, 11L)).thenReturn(Optional.of(memberMembership))

        val savedPasses = mutableListOf(expiredLegacyPass)
        whenever(passes.findAllByMembershipIdOrderByStartsOnDesc(100L))
            .thenAnswer { savedPasses.sortedByDescending { it.startsOn } }
        whenever(passes.saveAndFlush(any())).thenAnswer {
            val saved = it.getArgument<SeasonPass>(0)
            if (saved !in savedPasses) savedPasses.add(saved)
            saved
        }
        whenever(accounts.getReferenceById(1L)).thenReturn(manager)
        whenever(bookings.countPassCommitted(5L, 11L, LocalDate.of(2026, 11, 11), LocalDate.of(2027, 3, 31)))
            .thenReturn(4L)
        whenever(bookings.countPassCompleted(5L, 11L, LocalDate.of(2026, 11, 11), LocalDate.of(2027, 3, 31), LocalDate.of(2026, 11, 20)))
            .thenReturn(1L)

        // Setting totalNights < committed (4) succeeds and clamps remainingNights to 0
        val lowerSummary = service.update(1L, 5L, 11L, SeasonPassService.PassCommand(name = "시즌권", totalNights = 3))

        assertThat(lowerSummary.startsOn).isEqualTo(LocalDate.of(2026, 11, 11))
        assertThat(lowerSummary.endsOn).isEqualTo(LocalDate.of(2027, 3, 31))
        assertThat(lowerSummary.totalNights).isEqualTo(3)
        assertThat(lowerSummary.usedNights).isEqualTo(1)
        assertThat(lowerSummary.reservedNights).isEqualTo(3)
        assertThat(lowerSummary.remainingNights).isEqualTo(0)

        // Updating the active pass retains its window (2026-11-11 .. 2027-03-31)
        val raisedSummary = service.update(1L, 5L, 11L, SeasonPassService.PassCommand(name = "정규 5박권", totalNights = 5))

        assertThat(raisedSummary.startsOn).isEqualTo(LocalDate.of(2026, 11, 11))
        assertThat(raisedSummary.endsOn).isEqualTo(LocalDate.of(2027, 3, 31))
        assertThat(raisedSummary.totalNights).isEqualTo(5)
        assertThat(raisedSummary.remainingNights).isEqualTo(1)
        verify(audit, org.mockito.kotlin.times(2)).save(any())
    }

    @Test
    fun updateAfterMarchTargetsTheComingOctoberToMarchSeason() {
        // April 10, 2027 (KST): the 2026–27 season ended on March 31, so a new pass covers 2027-10-01 .. 2028-03-31.
        val aprilService = SeasonPassService(memberships, passes, bookings, audit, accounts,
            Clock.fixed(Instant.parse("2027-04-10T03:00:00Z"), ZoneOffset.UTC), days, houseCrews)
        val crew = crew()
        val manager = Account(id = 1L, status = AccountStatus.ACTIVE)
        val member = Account(id = 11L, status = AccountStatus.ACTIVE)
        val managerMembership = membership(10L, crew, manager, CrewRole.CREW_CAPTAIN, managerAccess = true)
        val memberMembership = membership(100L, crew, member, CrewRole.CREW_MEMBER)
        whenever(memberships.findAllByAccountIdAndStatus(1L, CrewMembershipStatus.ACTIVE)).thenReturn(listOf(managerMembership))
        whenever(memberships.findAllByAccountIdAndStatus(11L, CrewMembershipStatus.ACTIVE)).thenReturn(listOf(memberMembership))
        whenever(memberships.lockActiveMember(5L, 11L)).thenReturn(Optional.of(memberMembership))
        whenever(passes.findAllByMembershipIdOrderByStartsOnDesc(100L)).thenReturn(emptyList())
        val savedCaptor = argumentCaptor<SeasonPass>()
        whenever(passes.saveAndFlush(savedCaptor.capture())).thenAnswer { it.getArgument<SeasonPass>(0) }
        whenever(accounts.getReferenceById(1L)).thenReturn(manager)

        aprilService.update(1L, 5L, 11L, SeasonPassService.PassCommand(name = "시즌권", totalNights = 5))

        assertThat(savedCaptor.firstValue.startsOn).isEqualTo(LocalDate.of(2027, 10, 1))
        assertThat(savedCaptor.firstValue.endsOn).isEqualTo(LocalDate.of(2028, 3, 31))
    }

    @Test
    fun completeRequiresPastConfirmedStayAndNonManagerIsForbidden() {
        val crew = crew()
        val manager = Account(id = 1L, status = AccountStatus.ACTIVE)
        val member = Account(id = 11L, status = AccountStatus.ACTIVE)
        val managerMembership = membership(10L, crew, manager, CrewRole.CREW_CAPTAIN, managerAccess = true)
        val memberMembership = membership(100L, crew, member, CrewRole.CREW_MEMBER)

        whenever(memberships.findAllByAccountIdAndStatus(11L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(memberMembership))
        assertThatThrownBy { service.complete(11L, 5L, 900L, true) }
            .isInstanceOf(ForbiddenException::class.java)

        whenever(memberships.findAllByAccountIdAndStatus(1L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(managerMembership))

        val futureDay = ReservationDay(id = 1L, seasonHouse = crew.requireActiveSeasonHouse(), reservationDate = LocalDate.of(2026, 11, 20))
        val futureBooking = ReservationBooking(
            id = 900L,
            reservationDay = futureDay,
            bookingCrew = crew,
            requestedByAccount = member,
            participantAccount = member,
            status = ReservationStatus.CONFIRMED
        )
        whenever(days.findDayIdByBookingId(900L)).thenReturn(1L)
        whenever(days.lockById(1L)).thenReturn(Optional.of(futureDay))
        whenever(bookings.lockForCompletion(900L)).thenReturn(Optional.of(futureBooking))

        assertThatThrownBy { service.complete(1L, 5L, 900L, true) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("숙박일이 지난 후")

        val pastDay = ReservationDay(id = 2L, seasonHouse = crew.requireActiveSeasonHouse(), reservationDate = LocalDate.of(2026, 11, 19))
        val pastBooking = ReservationBooking(
            id = 901L,
            reservationDay = pastDay,
            bookingCrew = crew,
            requestedByAccount = member,
            participantAccount = member,
            status = ReservationStatus.CONFIRMED
        )
        whenever(days.findDayIdByBookingId(901L)).thenReturn(2L)
        whenever(days.lockById(2L)).thenReturn(Optional.of(pastDay))
        whenever(bookings.lockForCompletion(901L)).thenReturn(Optional.of(pastBooking))
        whenever(accounts.getReferenceById(1L)).thenReturn(manager)

        service.complete(1L, 5L, 901L, true)

        assertThat(pastBooking.stayCompleted).isTrue()
        assertThat(pastBooking.stayCompletedBy).isEqualTo(1L)
        verify(audit).save(any())
    }
}
