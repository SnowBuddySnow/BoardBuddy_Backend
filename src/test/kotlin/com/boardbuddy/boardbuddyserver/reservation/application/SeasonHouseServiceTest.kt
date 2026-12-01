package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.crew.domain.*
import com.boardbuddy.boardbuddyserver.crew.infrastructure.*
import com.boardbuddy.boardbuddyserver.event.infrastructure.ManagerActionLogRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationAccountTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationMessageRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.*
import java.time.*
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class SeasonHouseServiceTest {
    @Mock lateinit var houses: SeasonHouseRepository
    @Mock lateinit var links: SeasonHouseCrewRepository
    @Mock lateinit var crews: CoreCrewRepository
    @Mock lateinit var members: CrewMembershipRepository
    @Mock lateinit var accounts: AccountRepository
    @Mock lateinit var bookings: ReservationBookingRepository
    @Mock lateinit var audits: ManagerActionLogRepository
    @Mock lateinit var messages: NotificationMessageRepository
    @Mock lateinit var cancellations: ReservationCancellationService
    @Mock lateinit var targets: NotificationAccountTargetRepository
    private val now = LocalDateTime.of(2026, 12, 1, 12, 0)
    private val clock = Clock.fixed(now.toInstant(ZoneOffset.UTC), ZoneOffset.UTC)
    private val manager = Account(id = 1L)
    private val crew = CoreCrew(id = 10L, name = "첫 크루", crewPin = "1234", crewPinHash = "test", createDefaultSeasonHouse = false)
    private val partner = CoreCrew(id = 20L, name = "공동 크루", crewPin = "1234", crewPinHash = "test", createDefaultSeasonHouse = false)
    private val house = SeasonHouse(id = 50L, name = "공동 시즌방", dailyCapacity = 12, bookingWindowDays = 7, windowCountVersion = 2)
    private val owner = SeasonHouseCrew(id = 100L, seasonHouse = house, crew = crew, role = SeasonHouseCrewRole.OWNER, guaranteedCapacity = 4, joinedAt = now)
    private val cohost = SeasonHouseCrew(id = 200L, seasonHouse = house, crew = partner, role = SeasonHouseCrewRole.CO_HOST, guaranteedCapacity = 4, joinedAt = now)
    private lateinit var service: SeasonHouseService
    private fun membership(account: Account = manager, target: CoreCrew = crew, role: CrewRole = CrewRole.CREW_MANAGER) =
        CrewMembership(account = account, crew = target, role = role, status = CrewMembershipStatus.ACTIVE, joinedAt = now)
    @BeforeEach fun setup() {
        service = SeasonHouseService(houses, links, crews, members, accounts, bookings, audits, messages, targets, clock, cancellations)
    }
    private fun managerAccess() {
        whenever(accounts.findById(1)).thenReturn(Optional.of(manager))
        whenever(houses.findById(50)).thenReturn(Optional.of(house))
        whenever(links.findAllBySeasonHouseIdAndStatusOrderByIdAsc(50, SeasonHouseCrewStatus.ACTIVE)).thenReturn(listOf(owner, cohost))
        whenever(members.findAllByAccountIdAndStatus(1, CrewMembershipStatus.ACTIVE)).thenReturn(listOf(membership()))
    }
    private fun writable() {
        managerAccess()
        whenever(houses.findForUpdate(50)).thenReturn(Optional.of(house))
    }
    private fun saveHouse() { whenever(houses.saveAndFlush(any())).thenAnswer { it.arguments[0] } }

    @Test fun savingFromLegacyClientPreservesExactInclusiveWindow() {
        writable(); saveHouse()
        val view = service.updateHousePolicy(1, 50, SeasonHouseService.UpdateHousePolicyCommand(bookingWindowDays = 7, name = " 새 이름 "))
        assertThat(house.windowCountVersion).isEqualTo(2)
        assertThat(house.effectiveBookingWindowDays()).isEqualTo(7)
        assertThat(view.name).isEqualTo("새 이름")
        assertThat(view.sharedPoolCapacity).isEqualTo(4)
        verify(audits).save(argThat { actionType == "SEASON_HOUSE_POLICY_UPDATED" && seasonHouseId == 50L })
    }
    @Test fun explicitExactConversionKeepsLegacy367DayWindowRepresentable() {
        writable(); saveHouse()
        house.windowCountVersion = 1; house.bookingWindowDays = 366
        service.updateHousePolicy(1, 50, SeasonHouseService.UpdateHousePolicyCommand(bookingWindowDays = 367, windowCountVersion = 2))
        assertThat(house.windowCountVersion).isEqualTo(1)
        assertThat(house.effectiveBookingWindowDays()).isEqualTo(367)
    }
    @Test fun weeklyToAlwaysOpenAndExtremeCutoffUseExactNights() {
        writable(); saveHouse()
        house.openDayOfWeek = DayOfWeek.WEDNESDAY; house.openTimeKst = LocalTime.of(20, 0)
        service.updateHousePolicy(1, 50, SeasonHouseService.UpdateHousePolicyCommand(
            expectedVersion = house.version, active = false, dailyCapacity = 10, capacityLimited = false,
            alwaysOpen = true, bookingWindowDays = 7, windowCountVersion = 2, openOffsetDays = 14,
            cancelCutoffDayOffset = -7, cancelCutoffTimeKst = LocalTime.of(23, 59), guestDailyCapacity = 3))
        assertThat(house.openDayOfWeek).isNull(); assertThat(house.openTimeKst).isNull()
        assertThat(house.effectiveBookingWindowDays()).isEqualTo(7)
        assertThat(house.active).isFalse(); assertThat(house.capacityLimited).isFalse()
        assertThat(house.guestDailyCapacity).isEqualTo(3)
        assertThat(house.cancelCutoffDayOffset).isEqualTo(-7)
    }
    @Test fun weeklyPolicyAndGuestLimitClearingAreSupported() {
        writable(); saveHouse()
        service.updateHousePolicy(1, 50, SeasonHouseService.UpdateHousePolicyCommand(
            alwaysOpen = false, openDayOfWeek = DayOfWeek.FRIDAY, openTimeKst = LocalTime.of(18, 0), clearGuestDailyCapacity = true))
        assertThat(house.openDayOfWeek).isEqualTo(DayOfWeek.FRIDAY)
        assertThat(house.guestDailyCapacity).isNull()
    }
    @Test fun stalePolicyVersionFailsBeforeMutation() {
        writable()
        assertThatThrownBy { service.updateHousePolicy(1, 50, SeasonHouseService.UpdateHousePolicyCommand(expectedVersion = house.version + 1, name = "덮어쓰기")) }
            .isInstanceOf(SeasonHouseConflictException::class.java)
        assertThat(house.name).isEqualTo("공동 시즌방")
        verify(houses, never()).saveAndFlush(any())
    }
    @Test fun policyRejectsInvalidPairsRangesAndCapacityBelowGuarantees() {
        writable()
        val invalid = listOf(
            SeasonHouseService.UpdateHousePolicyCommand(dailyCapacity = 7),
            SeasonHouseService.UpdateHousePolicyCommand(name = " "),
            SeasonHouseService.UpdateHousePolicyCommand(openDayOfWeek = DayOfWeek.MONDAY),
            SeasonHouseService.UpdateHousePolicyCommand(openOffsetDays = -1),
            SeasonHouseService.UpdateHousePolicyCommand(bookingWindowDays = 367, windowCountVersion = 2),
            SeasonHouseService.UpdateHousePolicyCommand(cancelCutoffDayOffset = 2),
            SeasonHouseService.UpdateHousePolicyCommand(guestDailyCapacity = 13))
        invalid.forEach { command -> assertThatThrownBy { service.updateHousePolicy(1, 50, command) }.isInstanceOf(IllegalArgumentException::class.java) }
        verify(houses, never()).saveAndFlush(any())
    }
    @Test fun capacityReductionClampsGuestLimitAndNotifiesOnlyOtherManagers() {
        writable(); saveHouse()
        house.guestDailyCapacity = 12
        val otherManager = Account(id = 2L)
        whenever(members.findAllByCrewIdAndStatus(20, CrewMembershipStatus.ACTIVE)).thenReturn(listOf(
            membership(otherManager, partner), membership(otherManager, partner), membership(Account(id = 3), partner, CrewRole.CREW_MEMBER)))
        whenever(messages.save(any())).thenAnswer { it.arguments[0] }
        service.updateHousePolicy(1, 50, SeasonHouseService.UpdateHousePolicyCommand(dailyCapacity = 8))
        assertThat(house.guestDailyCapacity).isEqualTo(8)
        verify(targets, times(1)).save(argThat { account.id == 2L })
    }
    @Test fun crewSettingsUpdateIsVersionedAndPreservesOtherCrewLocalOptions() {
        writable(); saveHouse()
        whenever(links.saveAndFlush(any())).thenAnswer { it.arguments[0] }
        val view = service.updateCrewLink(1, 50, 10, SeasonHouseService.UpdateHouseCrewLinkCommand(
            expectedVersion = house.version, guaranteedCapacity = 5, displayLabel = "  알파인 ", badgeColor = SeasonHouseBadgeColor.EMERALD,
            teachingEnabled = false, guestEnabled = false, guestApprovalMode = GuestApprovalMode.OPEN_LINK, guestPerNightFeeKrw = 25000))
        assertThat(view.totalGuaranteedCapacity).isEqualTo(9)
        assertThat(owner.displayLabel).isEqualTo("알파인")
        assertThat(owner.guestPerNightFeeKrw).isEqualTo(25000)
        assertThat(cohost.guestPerNightFeeKrw).isZero()
        assertThat(cohost.guestEnabled).isTrue()
    }
    @Test fun quotaOverflowNegativeFeeAndStaleCrewVersionAreRejected() {
        writable()
        listOf(
            SeasonHouseService.UpdateHouseCrewLinkCommand(guaranteedCapacity = 9),
            SeasonHouseService.UpdateHouseCrewLinkCommand(guaranteedCapacity = -1),
            SeasonHouseService.UpdateHouseCrewLinkCommand(displayLabel = "x".repeat(13)),
            SeasonHouseService.UpdateHouseCrewLinkCommand(guestPerNightFeeKrw = -1)
        ).forEach { command -> assertThatThrownBy { service.updateCrewLink(1, 50, 10, command) }.isInstanceOf(IllegalArgumentException::class.java) }
        assertThatThrownBy { service.updateCrewLink(1, 50, 10, SeasonHouseService.UpdateHouseCrewLinkCommand(expectedVersion = house.version + 1)) }
            .isInstanceOf(SeasonHouseConflictException::class.java)
    }
    @Test fun regularMemberCanReadButCannotManageAndOutsiderCannotRead() {
        managerAccess()
        whenever(members.findAllByAccountIdAndStatus(1, CrewMembershipStatus.ACTIVE)).thenReturn(listOf(membership(role = CrewRole.CREW_MEMBER)))
        assertThat(service.getHouse(1, 50).canManage).isFalse()
        assertThatThrownBy { service.requireHouseManager(1, 50) }.isInstanceOf(ForbiddenException::class.java)
        whenever(members.findAllByAccountIdAndStatus(1, CrewMembershipStatus.ACTIVE)).thenReturn(emptyList())
        assertThatThrownBy { service.requireHouseMember(1, 50) }.isInstanceOf(ForbiddenException::class.java)
    }
    @Test fun clearingCrewLabelFallsBackToCrewName() {
        writable(); saveHouse()
        owner.displayLabel = "기존"
        service.updateCrewLink(1, 50, 10, SeasonHouseService.UpdateHouseCrewLinkCommand(clearDisplayLabel = true))
        assertThat(owner.displayLabel).isNull()
        assertThat(owner.effectiveDisplayLabel()).isEqualTo(crew.name)
    }
    @Test fun partnerManagerCanAdjustQuotaAndDisplayButCannotEditOtherCrewLocalOptions() {
        writable(); saveHouse()
        whenever(links.saveAndFlush(any())).thenAnswer { it.arguments[0] }
        val updated = service.updateCrewLink(1, 50, 20, SeasonHouseService.UpdateHouseCrewLinkCommand(
            expectedVersion = house.version, guaranteedCapacity = 5, displayLabel = "공동팀", badgeColor = SeasonHouseBadgeColor.ROSE))
        assertThat(updated.totalGuaranteedCapacity).isEqualTo(9)
        assertThat(cohost.displayLabel).isEqualTo("공동팀")
        listOf(
            SeasonHouseService.UpdateHouseCrewLinkCommand(teachingEnabled = true),
            SeasonHouseService.UpdateHouseCrewLinkCommand(guestEnabled = false),
            SeasonHouseService.UpdateHouseCrewLinkCommand(guestApprovalMode = GuestApprovalMode.OPEN_LINK),
            SeasonHouseService.UpdateHouseCrewLinkCommand(guestPerNightFeeKrw = 15000)
        ).forEach { command ->
            assertThatThrownBy { service.updateCrewLink(1, 50, 20, command) }.isInstanceOf(ForbiddenException::class.java)
        }
        assertThat(cohost.guestPerNightFeeKrw).isZero()
        assertThat(cohost.teachingEnabled).isFalse()
    }
}
