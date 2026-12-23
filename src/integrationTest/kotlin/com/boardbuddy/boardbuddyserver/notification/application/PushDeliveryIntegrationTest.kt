package com.boardbuddy.boardbuddyserver.notification.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.crew.application.CrewApplicationResolved
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembership
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CoreCrewRepository
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationAudienceType
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationChannel
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationDevice
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationDeviceRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDateTime

@SpringBootTest(properties = [
    "boardbuddy.expo-push.enabled=true", "boardbuddy.expo-push.access-token=fake",
    "boardbuddy.background-jobs.enabled=false"
])
class PushDeliveryIntegrationTest {
    companion object {
        private val mysql = IntegrationMySql("push_delivery")

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) = mysql.register(registry)
    }

    @Autowired private lateinit var db: JdbcTemplate
    @Autowired private lateinit var transactions: TransactionTemplate
    @Autowired private lateinit var clock: Clock
    @Autowired private lateinit var accounts: AccountRepository
    @Autowired private lateinit var crews: CoreCrewRepository
    @Autowired private lateinit var memberships: CrewMembershipRepository
    @Autowired private lateinit var devices: NotificationDeviceRepository
    @Autowired private lateinit var registration: NotificationDeviceService
    @Autowired private lateinit var notifications: NotificationService
    @Autowired private lateinit var outbox: PushOutbox
    @Autowired private lateinit var delivery: PushDelivery
    @MockitoBean private lateinit var transport: PushTransport

    private lateinit var admin: Account
    private lateinit var member: Account
    private lateinit var secret: String
    private val command = NotificationService.CreateCommand(
        "NOTICE", "private", "private", channels = setOf(NotificationChannel.MOBILE_PUSH)
    )
    private val installation = NotificationDeviceService.RegisterCommand(
        "first-installation", NotificationDevice.Platform.IOS, NotificationDevice.Provider.EXPO,
        "ExpoPushToken[first]", null
    )

    private fun now() = LocalDateTime.now(clock)
    private fun global(c: NotificationService.CreateCommand = command) = notifications.createGlobal(admin.id!!, c)
    private fun due() = db.update("UPDATE notification_push_deliveries SET due_at = ?", now().minusMinutes(1))

    @BeforeEach
    fun setup() {
        db.update("DELETE FROM notification_messages")
        db.update("DELETE FROM notification_devices")
        admin = accounts.save(Account(status = AccountStatus.ACTIVE, isPlatformAdmin = true))
        member = accounts.save(Account(status = AccountStatus.ACTIVE))
        secret = registration.register(member.id!!, installation).installationSecret!!
    }

    @Test
    fun membershipResultUsesMemberAlertAndAReceiptCompletesTheDelivery() {
        notifications.crewApplicationResolved(CrewApplicationResolved(member.id!!, "Club", true))
        assertThat(notifications.feed(member.id!!, 1).items.single().channels)
            .containsExactlyInAnyOrder(NotificationChannel.IN_APP, NotificationChannel.MOBILE_PUSH)
        whenever(transport.send(any())).thenReturn(PushResult.Accepted("ticket"))
        whenever(transport.receipt("ticket")).thenReturn(PushResult.Delivered)
        delivery.drain()
        assertThat(due()).isEqualTo(1)
        delivery.drain()
        verify(transport).send(installation.pushToken)
        verify(transport).receipt("ticket")
        assertThat(due()).isZero()
    }

    @Test
    fun rollbackInAppOnlyFutureExpiredStaleAndAlreadyReadDoNotSend() {
        transactions.executeWithoutResult {
            global()
            it.setRollbackOnly()
        }
        global(command.copy(channels = null))
        global(command.copy(publishedAt = now().plusHours(1)))
        global(command.copy(expiresAt = now().minusSeconds(1)))
        global(command.copy(publishedAt = now().minusHours(2)))
        notifications.markRead(member.id!!, global().id!!)
        repeat(5) { delivery.drain() }
        verifyNoInteractions(transport)
        assertThat(db.queryForObject("SELECT COUNT(*) FROM notification_push_outbox", Int::class.java)).isEqualTo(1)
        assertThat(due()).isZero()
    }

    @Test
    fun receiptRetriesNeverResendAndStaleReceiptCannotRemoveNewToken() {
        global()
        whenever(transport.send(any())).thenReturn(PushResult.Accepted("abc"))
        whenever(transport.receipt("abc")).thenReturn(PushResult.Retry, PushResult.Unregistered)
        delivery.drain()
        delivery.drain()
        verify(transport, never()).receipt(any())
        due()
        delivery.drain()
        registration.register(member.id!!, installation.copy(installationSecret = secret, pushToken = "ExpoPushToken[new]"))
        due()
        delivery.drain()
        verify(transport).send(installation.pushToken)
        verify(transport, times(2)).receipt("abc")
        assertThat(devices.findByInstallationId(installation.installationId)!!.pushToken).isEqualTo("ExpoPushToken[new]")
        assertThat(due()).isZero()
    }

    @Test
    fun retryBudgetAndInvalidDeviceCleanup() {
        global()
        whenever(transport.send(any())).thenReturn(PushResult.Retry)
        repeat(4) { delivery.drain(); due() }
        verify(transport, times(3)).send(installation.pushToken)
        assertThat(due()).isZero()
        global()
        whenever(transport.send(any())).thenReturn(PushResult.Accepted("abc"))
        whenever(transport.receipt("abc")).thenReturn(PushResult.Unregistered)
        delivery.drain()
        due()
        delivery.drain()
        assertThat(devices.findByInstallationId(installation.installationId)).isNull()
        assertThat(due()).isZero()
    }

    @Test
    fun leaseRecoversAfterInterruptionAndStaleWorkerCannotInvalidateRegistration() {
        global()
        assertThat(outbox.expandNext(now())).isTrue()
        assertThat(outbox.expandNext(now())).isFalse()
        val first = outbox.claim(now())!!
        assertThat(outbox.claim(now())).isNull()
        due()
        val next = outbox.claim(now())!!
        outbox.complete(first, PushResult.Unregistered, now())
        assertThat(outbox.tokenFor(next, now())).isEqualTo(installation.pushToken)
        registration.register(admin.id!!, installation.copy(installationSecret = secret))
        assertThat(outbox.tokenFor(next, now())).isNull()
        outbox.complete(next, PushResult.Unregistered, now())
        assertThat(devices.findByInstallationId(installation.installationId)!!.account.id).isEqualTo(admin.id)
    }

    @Test
    fun crewAndAccountTargetsExcludeOutsidersAndRecheckMembershipAndStatusBeforeSend() {
        val crew = crews.save(CoreCrew(
            name = "Push Club", status = CrewStatus.ACTIVE, crewPinHash = "hash", crewPin = "1234"
        ))
        fun join(account: Account, role: CrewRole) = memberships.save(CrewMembership(
            account = account, crew = crew, role = role, managerAccess = role == CrewRole.CREW_CAPTAIN,
            status = CrewMembershipStatus.ACTIVE, joinedAt = now()
        ))
        join(admin, CrewRole.CREW_CAPTAIN)
        val membership = join(member, CrewRole.CREW_MEMBER)
        val outsider = accounts.save(Account(status = AccountStatus.ACTIVE))
        registration.register(outsider.id!!, installation.copy(
            installationId = "other-device", pushToken = "ExpoPushToken[outsider]"
        ))
        fun publish(type: NotificationAudienceType) = notifications.createManager(
            admin.id!!, crew.id!!, NotificationService.ManagerCreateCommand(type, listOf(member.id!!), command)
        )
        whenever(transport.send(any())).thenReturn(PushResult.Accepted("abc"))
        publish(NotificationAudienceType.ACCOUNT)
        delivery.drain()
        publish(NotificationAudienceType.CREW)
        assertThat(outbox.expandNext(now())).isTrue()
        assertThat(db.queryForObject("SELECT COUNT(*) FROM notification_push_deliveries", Int::class.java)).isEqualTo(2)
        membership.status = CrewMembershipStatus.LEFT
        memberships.save(membership)
        delivery.drain()
        global()
        assertThat(outbox.expandNext(now())).isTrue()
        member.status = AccountStatus.SUSPENDED
        accounts.save(member)
        registration.unregister(outsider.id!!, "other-device")
        delivery.drain()
        verify(transport).send(installation.pushToken)
        verify(transport, never()).send("ExpoPushToken[outsider]")
    }
}
