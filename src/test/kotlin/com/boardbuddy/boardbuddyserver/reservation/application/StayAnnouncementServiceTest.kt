package com.boardbuddy.boardbuddyserver.reservation.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationAccountTarget
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationMessage
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationSenderType
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationAccountTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationMessageRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationReceiptRepository
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationDay
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import com.boardbuddy.boardbuddyserver.reservation.domain.StayAnnouncement
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationDayRepository
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.StayAnnouncementRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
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
    @Mock lateinit var crews: CoreCrewRepository
    @Mock lateinit var memberships: CrewMembershipRepository
    @Mock lateinit var days: ReservationDayRepository
    @Mock lateinit var announcements: StayAnnouncementRepository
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
            access, crews, memberships, days, announcements, messages, targets, receipts, accounts, profiles, fixedClock
        )
    }

    @Test
    fun sendTargetsOnlyConfirmedDistinctRecipientsAndHandlesIdempotentRequestKey() {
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
        val managerMembership = CrewMembership(
            id = 10L, crew = crew, account = manager, role = CrewRole.CREW_CAPTAIN,
            managerAccess = true, status = CrewMembershipStatus.ACTIVE, joinedAt = LocalDateTime.of(2026, 10, 1, 9, 0)
        )
        val day = ReservationDay(id = 100L, crew = crew, reservationDate = date)
        day.bookings.addAll(
            listOf(
                ReservationBooking(
                    id = 1L, reservationDay = day, requestedByAccount = confirmedMember,
                    participantAccount = confirmedMember, status = ReservationStatus.CONFIRMED
                ),
                ReservationBooking(
                    id = 2L, reservationDay = day, requestedByAccount = waitingMember,
                    participantAccount = waitingMember, status = ReservationStatus.WAITING
                )
            )
        )

        val requestKey = "stay-announce-2026-11-21-001"
        whenever(memberships.lockActiveMember(5L, 1L)).thenReturn(Optional.of(managerMembership))
        whenever(accounts.findById(1L)).thenReturn(Optional.of(manager))
        whenever(crews.findById(5L)).thenReturn(Optional.of(crew))
        whenever(announcements.findByCrewIdAndRequestKey(5L, requestKey)).thenReturn(null)
        whenever(days.findByCrewAndReservationDate(crew, date)).thenReturn(Optional.of(day))

        val savedMessage = NotificationMessage(
            id = 500L,
            type = "STAY_ANNOUNCEMENT",
            senderType = NotificationSenderType.MANAGER,
            senderAccount = manager,
            title = "체크인 안내",
            body = "비밀번호 1234*",
            publishedAt = LocalDateTime.now(fixedClock)
        )
        whenever(messages.save(any())).thenReturn(savedMessage)
        val savedAnnouncement = StayAnnouncement(id = 700L, crewId = 5L, stayDate = date, requestKey = requestKey, notification = savedMessage)
        whenever(announcements.saveAndFlush(any())).thenReturn(savedAnnouncement)

        val target = NotificationAccountTarget(savedMessage, confirmedMember)
        whenever(targets.findAllByNotificationIdIn(listOf(500L))).thenReturn(listOf(target))
        whenever(receipts.findAllByNotification_IdIn(listOf(500L))).thenReturn(emptyList())
        whenever(profiles.findByAccountIdIn(setOf(2L))).thenReturn(
            listOf(AccountProfile(accountId = 2L, account = confirmedMember, displayName = "김확정", gender = ProfileGender.FEMALE))
        )

        val view = service.send(1L, 5L, date, requestKey, "  체크인 안내  ", " 비밀번호 1234* ")

        assertThat(view.id).isEqualTo(700L)
        assertThat(view.recipients).hasSize(1)
        assertThat(view.recipients[0].accountId).isEqualTo(2L)
        assertThat(view.recipients[0].name).isEqualTo("김확정")
        verify(targets, times(1)).save(any())

        // Duplicate requestKey with same payload returns existing view without resending
        whenever(announcements.findByCrewIdAndRequestKey(5L, requestKey)).thenReturn(savedAnnouncement)
        val retried = service.send(1L, 5L, date, requestKey, "체크인 안내", "비밀번호 1234*")
        assertThat(retried.id).isEqualTo(700L)
        verify(messages, times(1)).save(any())

        // Duplicate requestKey with different body is rejected
        assertThatThrownBy {
            service.send(1L, 5L, date, requestKey, "체크인 안내", "다른 내용")
        }.isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("다른 공지")
    }
}
