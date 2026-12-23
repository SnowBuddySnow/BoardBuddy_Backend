package com.boardbuddy.boardbuddyserver.notification.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.crew.application.CrewApplicationResolved
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationAccountTarget
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationAudienceType
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationChannel
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationCrewTarget
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationGlobalTarget
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationMessage
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationReceipt
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationSenderType
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationAccountTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationCrewTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationGlobalTargetRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationMessageRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationReceiptRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.eq
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.data.domain.PageRequest
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class NotificationServiceTest {

    @Mock lateinit var messages: NotificationMessageRepository
    @Mock lateinit var receipts: NotificationReceiptRepository
    @Mock lateinit var globalTargets: NotificationGlobalTargetRepository
    @Mock lateinit var accountTargets: NotificationAccountTargetRepository
    @Mock lateinit var crewTargets: NotificationCrewTargetRepository
    @Mock lateinit var accounts: AccountRepository
    @Mock lateinit var memberships: CrewMembershipRepository

    private val fixedClock: Clock = Clock.fixed(Instant.parse("2026-11-20T03:00:00Z"), ZoneOffset.UTC)
    private val now: LocalDateTime = LocalDateTime.now(fixedClock)

    private lateinit var service: NotificationService

    @BeforeEach
    fun setUp() {
        service = NotificationService(
            messages,
            receipts,
            globalTargets,
            accountTargets,
            crewTargets,
            accounts,
            memberships,
            fixedClock,
            org.mockito.kotlin.mock()
        )
    }

    @Test
    fun crewApplicationResolvedCreatesApprovedAndRejectedSystemNotifications() {
        val applicant = Account(id = 7L, status = AccountStatus.ACTIVE)
        whenever(accounts.findById(7L)).thenReturn(Optional.of(applicant))
        whenever(messages.save(any())).thenAnswer { it.getArgument<NotificationMessage>(0) }

        service.crewApplicationResolved(CrewApplicationResolved(accountId = 7L, crewName = "알파인 크루", approved = true))
        service.crewApplicationResolved(CrewApplicationResolved(accountId = 7L, crewName = "알파인 크루", approved = false))

        val messageCaptor = argumentCaptor<NotificationMessage>()
        verify(messages, times(2)).save(messageCaptor.capture())
        assertThat(messageCaptor.firstValue.type).isEqualTo("CREW_APPLICATION_APPROVED")
        assertThat(messageCaptor.firstValue.senderType).isEqualTo(NotificationSenderType.SYSTEM)
        assertThat(messageCaptor.firstValue.body).contains("알파인 크루")
        assertThat(messageCaptor.secondValue.type).isEqualTo("CREW_APPLICATION_REJECTED")
        assertThat(messageCaptor.secondValue.body).contains("반려")
        verify(accountTargets, times(2)).save(any<NotificationAccountTarget>())
    }

    @Test
    fun feedCalculatesUnreadCountAudienceAndCoercesLimit() {
        val account = Account(id = 10L, status = AccountStatus.ACTIVE)
        val globalMsg = NotificationMessage(
            id = 101L,
            type = "NOTICE",
            senderType = NotificationSenderType.DEVELOPER,
            title = "Global",
            body = "Global body",
            publishedAt = now.minusHours(2)
        )
        val accountMsg = NotificationMessage(
            id = 102L,
            type = "EVENT",
            senderType = NotificationSenderType.MANAGER,
            title = "Direct",
            body = "Direct body",
            publishedAt = now.minusHours(1)
        )
        val readReceipt = NotificationReceipt(globalMsg, account, now.minusMinutes(30))

        whenever(memberships.findAllByAccountIdAndStatus(10L, CrewMembershipStatus.ACTIVE))
            .thenReturn(emptyList())
        whenever(messages.findVisible(eq(10L), eq(listOf(-1L)), eq(now), eq(PageRequest.of(0, 100))))
            .thenReturn(listOf(globalMsg, accountMsg))
        whenever(receipts.findAllByAccount_IdAndNotification_IdIn(10L, listOf(101L, 102L)))
            .thenReturn(listOf(readReceipt))
        whenever(globalTargets.existsById(101L)).thenReturn(true)
        whenever(globalTargets.existsById(102L)).thenReturn(false)
        whenever(accountTargets.existsByNotification_IdAndAccount_Id(102L, 10L)).thenReturn(true)

        val feed = service.feed(10L, 500)

        assertThat(feed.items).hasSize(2)
        assertThat(feed.unreadCount).isEqualTo(1)
        assertThat(feed.items[0].audienceType).isEqualTo(NotificationAudienceType.GLOBAL)
        assertThat(feed.items[0].read).isTrue()
        assertThat(feed.items[1].audienceType).isEqualTo(NotificationAudienceType.ACCOUNT)
        assertThat(feed.items[1].read).isFalse()
    }

    @Test
    fun markReadCreatesReceiptWhenVisibleAndRejectsExpiredOrInvisible() {
        val account = Account(id = 10L, status = AccountStatus.ACTIVE)
        val visibleMessage = NotificationMessage(
            id = 201L,
            type = "NOTICE",
            senderType = NotificationSenderType.DEVELOPER,
            title = "Active",
            body = "Body",
            publishedAt = now.minusMinutes(10),
            expiresAt = now.plusHours(1)
        )
        whenever(messages.findById(201L)).thenReturn(Optional.of(visibleMessage))
        whenever(memberships.findAllByAccountIdAndStatus(10L, CrewMembershipStatus.ACTIVE)).thenReturn(emptyList())
        whenever(globalTargets.existsById(201L)).thenReturn(true)
        whenever(accounts.findById(10L)).thenReturn(Optional.of(account))
        whenever(receipts.findByAccount_IdAndNotification_Id(10L, 201L)).thenReturn(Optional.empty())

        service.markRead(10L, 201L)

        val receiptCaptor = argumentCaptor<NotificationReceipt>()
        verify(receipts).save(receiptCaptor.capture())
        assertThat(receiptCaptor.firstValue.readAt).isEqualTo(now)

        val expiredMessage = NotificationMessage(
            id = 202L,
            type = "NOTICE",
            senderType = NotificationSenderType.DEVELOPER,
            title = "Expired",
            body = "Body",
            publishedAt = now.minusHours(2),
            expiresAt = now
        )
        whenever(messages.findById(202L)).thenReturn(Optional.of(expiredMessage))

        assertThatThrownBy { service.markRead(10L, 202L) }
            .isInstanceOf(ForbiddenException::class.java)
    }

    @Test
    fun createGlobalRequiresPlatformAdminAndAlwaysIncludesInAppChannel() {
        val nonAdmin = Account(id = 20L, status = AccountStatus.ACTIVE, isPlatformAdmin = false)
        val admin = Account(id = 21L, status = AccountStatus.ACTIVE, isPlatformAdmin = true)
        whenever(accounts.findById(20L)).thenReturn(Optional.of(nonAdmin))
        whenever(accounts.findById(21L)).thenReturn(Optional.of(admin))
        whenever(messages.save(any())).thenAnswer { invocation ->
            val msg = invocation.getArgument<NotificationMessage>(0)
            msg.id = 301L
            msg
        }

        val command = NotificationService.CreateCommand(
            type = "SYSTEM",
            title = "Maintenance",
            body = "Planned upgrade",
            channels = emptySet()
        )

        assertThatThrownBy { service.createGlobal(20L, command) }
            .isInstanceOf(ForbiddenException::class.java)

        val created = service.createGlobal(21L, command)

        assertThat(created.id).isEqualTo(301L)
        assertThat(created.audienceType).isEqualTo(NotificationAudienceType.GLOBAL)
        assertThat(created.channels).contains(NotificationChannel.IN_APP)
        verify(globalTargets).save(any<NotificationGlobalTarget>())
    }

    @Test
    fun createManagerSupportsCrewAndValidatedAccountTargets() {
        val manager = Account(id = 30L, status = AccountStatus.ACTIVE)
        val memberA = Account(id = 31L, status = AccountStatus.ACTIVE)
        val crew = CoreCrew(
            id = 5L,
            name = "Alpha Crew",
            status = CrewStatus.ACTIVE,
            dailyCapacity = 20,
            capacityLimited = true,
            reservationPeriodLimitDays = 14,
            crewPinHash = "hash",
            crewPin = "1234"
        )
        val managerMembership = CrewMembership(
            id = 1L,
            crew = crew,
            account = manager,
            role = CrewRole.CREW_CAPTAIN,
            managerAccess = true,
            status = CrewMembershipStatus.ACTIVE,
            joinedAt = now.minusDays(10)
        )
        val memberAMembership = CrewMembership(
            id = 2L,
            crew = crew,
            account = memberA,
            role = CrewRole.CREW_MEMBER,
            status = CrewMembershipStatus.ACTIVE,
            joinedAt = now.minusDays(5)
        )

        whenever(accounts.findById(30L)).thenReturn(Optional.of(manager))
        whenever(memberships.findAllByAccountIdAndStatus(30L, CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(managerMembership))
        whenever(messages.save(any())).thenAnswer { invocation ->
            val msg = invocation.getArgument<NotificationMessage>(0)
            msg.id = 401L
            msg
        }

        val baseMsg = NotificationService.CreateCommand("CREW_NOTICE", "Title", "Body")
        val crewItems = service.createManager(
            30L,
            5L,
            NotificationService.ManagerCreateCommand(NotificationAudienceType.CREW, null, baseMsg)
        )
        assertThat(crewItems).hasSize(1)
        assertThat(crewItems[0].audienceType).isEqualTo(NotificationAudienceType.CREW)
        verify(crewTargets).save(any<NotificationCrewTarget>())

        assertThatThrownBy {
            service.createManager(
                30L,
                5L,
                NotificationService.ManagerCreateCommand(NotificationAudienceType.ACCOUNT, emptyList(), baseMsg)
            )
        }.isInstanceOf(IllegalArgumentException::class.java)

        whenever(memberships.findAllByCrewIdAndAccountIdInAndStatus(5L, linkedSetOf(31L, 99L), CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(memberAMembership))

        assertThatThrownBy {
            service.createManager(
                30L,
                5L,
                NotificationService.ManagerCreateCommand(NotificationAudienceType.ACCOUNT, listOf(31L, 99L), baseMsg)
            )
        }.isInstanceOf(ForbiddenException::class.java)

        whenever(memberships.findAllByCrewIdAndAccountIdInAndStatus(5L, linkedSetOf(31L), CrewMembershipStatus.ACTIVE))
            .thenReturn(listOf(memberAMembership))
        whenever(accounts.getReferenceById(31L)).thenReturn(memberA)

        val accountItems = service.createManager(
            30L,
            5L,
            NotificationService.ManagerCreateCommand(NotificationAudienceType.ACCOUNT, listOf(31L, 31L), baseMsg)
        )
        assertThat(accountItems).hasSize(1)
        assertThat(accountItems[0].audienceType).isEqualTo(NotificationAudienceType.ACCOUNT)
        verify(accountTargets).save(any())
    }

    @Test
    fun markReadThrowsNotFoundWhenNotificationMissing() {
        whenever(messages.findById(999L)).thenReturn(Optional.empty())

        assertThatThrownBy { service.markRead(10L, 999L) }
            .isInstanceOf(ResourceNotFoundException::class.java)
        verify(receipts, never()).save(any())
    }
}
