package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationAccountTarget
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationMessage
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationSenderType
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationAccountTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationMessageRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationReceiptRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class StayAnnouncementServiceTest {

    @Mock lateinit var access: SeasonPassService
    @Mock lateinit var seasonHouseService: SeasonHouseService
    @Mock lateinit var days: ReservationDayRepository
    @Mock lateinit var messages: NotificationMessageRepository
    @Mock lateinit var targets: NotificationAccountTargetRepository
    @Mock lateinit var receipts: NotificationReceiptRepository
    @Mock lateinit var accounts: AccountRepository
    @Mock lateinit var profiles: AccountProfileRepository

    private val fixedClock = Clock.fixed(Instant.parse("2026-11-20T03:00:00Z"), ZoneOffset.UTC)
    private val date = LocalDate.of(2026, 11, 21)
    private lateinit var service: StayAnnouncementService

    @BeforeEach
    fun setUp() {
        service = StayAnnouncementService(
            access, seasonHouseService, days, messages, targets, receipts, accounts, profiles, fixedClock
        )
    }

    @Test
    fun sendTargetsOnlyConfirmedDistinctRecipientsDirectlyOnNotificationMessages() {
        val manager = Account(id = 1L, status = AccountStatus.ACTIVE)
        val confirmedMember = Account(id = 2L, status = AccountStatus.ACTIVE)
        val waitingMember = Account(id = 3L, status = AccountStatus.ACTIVE)
        val crew = CoreCrew(
            id = 5L,
            name = "Alpine",
            status = CrewStatus.ACTIVE,
            dailyCapacity = 10,
            capacityLimited = true,
            reservationPeriodLimitDays = 14,
            crewPinHash = "hash",
            crewPin = "1234"
        )
        val link = crew.requireActiveSeasonHouseLink().also { it.id = 50L; it.seasonHouse.id = 5000L }
        val house = link.seasonHouse
        val day = ReservationDay(id = 100L, seasonHouse = house, reservationDate = date)
        day.bookings.addAll(
            listOf(
                ReservationBooking(
                    id = 1L, reservationDay = day, bookingCrew = crew, requestedByAccount = confirmedMember,
                    participantAccount = confirmedMember, status = ReservationStatus.CONFIRMED
                ),
                ReservationBooking(
                    id = 2L, reservationDay = day, bookingCrew = crew, requestedByAccount = waitingMember,
                    participantAccount = waitingMember, status = ReservationStatus.WAITING
                )
            )
        )

        whenever(accounts.findById(1L)).thenReturn(Optional.of(manager))
        whenever(seasonHouseService.requireActiveLinkForCrew(5L)).thenReturn(link)
        whenever(days.findBySeasonHouseAndReservationDate(house, date)).thenReturn(Optional.of(day))

        val savedMessage = NotificationMessage(
            id = 500L,
            type = "STAY_ANNOUNCEMENT",
            senderType = NotificationSenderType.MANAGER,
            senderAccount = manager,
            contextCrewId = 5L,
            contextDate = date,
            title = "체크인 안내",
            body = "비밀번호 1234*",
            publishedAt = LocalDateTime.now(fixedClock)
        )
        whenever(messages.save(any())).thenReturn(savedMessage)

        val target = NotificationAccountTarget(savedMessage, confirmedMember)
        whenever(targets.findAllByNotificationIdIn(listOf(500L))).thenReturn(listOf(target))
        whenever(receipts.findAllByNotification_IdIn(listOf(500L))).thenReturn(emptyList())
        whenever(profiles.findByAccountIdIn(setOf(2L))).thenReturn(
            listOf(AccountProfile(accountId = 2L, account = confirmedMember, displayName = "김확정", gender = ProfileGender.FEMALE))
        )

        val view = service.send(1L, 5L, date, "  체크인 안내  ", " 비밀번호 1234* ")

        assertThat(view.id).isEqualTo(500L)
        assertThat(view.stayDate).isEqualTo(date)
        assertThat(view.recipients).hasSize(1)
        assertThat(view.recipients[0].accountId).isEqualTo(2L)
        assertThat(view.recipients[0].name).isEqualTo("김확정")
        verify(targets, times(1)).save(any())
    }
}
