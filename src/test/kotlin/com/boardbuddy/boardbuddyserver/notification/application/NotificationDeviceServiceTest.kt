package com.boardbuddy.boardbuddyserver.notification.application

import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationDevice
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationDeviceRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mock
import org.mockito.junit.jupiter.MockitoExtension
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.OptimisticLockingFailureException
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.HexFormat
import java.util.Optional

@ExtendWith(MockitoExtension::class)
class NotificationDeviceServiceTest {
    @Mock lateinit var devices: NotificationDeviceRepository
    @Mock lateinit var accounts: AccountRepository

    private val clock = Clock.fixed(Instant.parse("2026-12-18T03:00:00Z"), ZoneId.of("Asia/Seoul"))
    private val now = LocalDateTime.now(clock)
    private val account = Account(id = 10L, status = AccountStatus.ACTIVE)
    private lateinit var service: NotificationDeviceService

    @BeforeEach
    fun setUp() {
        service = NotificationDeviceService(devices, accounts, clock)
    }

    private fun command(id: String = "install-0001", token: String = "ExponentPushToken[synthetic]", secret: String? = null, appVersion: String? = "1.2.3") =
        NotificationDeviceService.RegisterCommand(id, NotificationDevice.Platform.IOS, NotificationDevice.Provider.EXPO, token, appVersion, secret)

    private fun sha256(value: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

    private fun device(id: Long, installationId: String, secret: String = "secret-$id", registeredAt: LocalDateTime = now) = NotificationDevice(
        id = id, account = account, installationId = installationId, platform = NotificationDevice.Platform.IOS,
        provider = NotificationDevice.Provider.EXPO, pushToken = "ExponentPushToken[t$id]", secretHash = sha256(secret),
        appVersion = null, registeredAt = registeredAt
    )

    private fun activeAccount() = whenever(accounts.findForCrewJoin(10L)).thenReturn(Optional.of(account))

    private fun savesWithId(id: Long) = whenever(devices.saveAndFlush(any<NotificationDevice>()))
        .thenAnswer { (it.arguments[0] as NotificationDevice).apply { this.id = id } }

    @Test
    fun aNewInstallationIsIssuedASecretAndOnlyItsHashIsStored() {
        activeAccount()
        savesWithId(1L)
        whenever(devices.findAllByAccountId(10L)).thenReturn(emptyList())

        val result = service.register(10L, command())

        val secret = result.installationSecret!!
        assertThat(secret).hasSizeGreaterThanOrEqualTo(43)
        val saved = argumentCaptor<NotificationDevice>().also { verify(devices).saveAndFlush(it.capture()) }.firstValue
        assertThat(saved.secretHash).isEqualTo(sha256(secret)).isNotEqualTo(secret)
        assertThat(saved.registeredAt).isEqualTo(now)
    }

    @Test
    fun anExistingInstallationMovesOnlyWithItsSecretAndIssuesNoNewOne() {
        activeAccount()
        val existing = device(5L, "install-0001", secret = "held-secret")
        whenever(devices.findByInstallationId("install-0001")).thenReturn(existing)

        assertThatThrownBy { service.register(10L, command(secret = null)) }.isInstanceOf(InstallationSecretMismatchException::class.java)
        assertThatThrownBy { service.register(10L, command(secret = "wrong")) }
            .isInstanceOfSatisfying(InstallationSecretMismatchException::class.java) { assertThat(it.code).isEqualTo("INSTALLATION_SECRET_MISMATCH") }
        assertThatThrownBy { service.register(10L, command(secret = "x".repeat(129))) }.isInstanceOf(InstallationSecretMismatchException::class.java)
        verify(devices, never()).saveAndFlush(any<NotificationDevice>())

        savesWithId(5L)
        whenever(devices.findAllByAccountId(10L)).thenReturn(listOf(existing))
        val result = service.register(10L, command(secret = "held-secret"))
        assertThat(result.installationSecret).isNull()
        assertThat(existing.pushToken).isEqualTo("ExponentPushToken[synthetic]")
        assertThat(existing.registeredAt).isEqualTo(now.plusNanos(1_000))
    }

    @Test
    fun aTokenThatMovedToANewInstallationIsReleasedFromTheOldOne() {
        activeAccount()
        savesWithId(2L)
        val old = device(1L, "install-old-1")
        whenever(devices.findByProviderAndPushToken(NotificationDevice.Provider.EXPO, "ExponentPushToken[synthetic]")).thenReturn(old)
        whenever(devices.findAllByAccountId(10L)).thenReturn(emptyList())

        service.register(10L, command(id = "install-new-1"))

        verify(devices).deleteIfOwnedBy(1L, 10L)
    }

    @Test
    fun anotherActiveMembersTokenIsRefusedButADeletedMembersIsReleased() {
        activeAccount()
        val stranger = Account(id = 20L, status = AccountStatus.ACTIVE)
        val held = device(1L, "install-held-1").apply { this.account = stranger }
        whenever(devices.findByProviderAndPushToken(NotificationDevice.Provider.EXPO, "ExponentPushToken[synthetic]")).thenReturn(held)

        assertThatThrownBy { service.register(10L, command(id = "install-new-2")) }
            .isInstanceOf(PushTokenInUseException::class.java)
            .hasMessageNotContaining("synthetic")
        verify(devices, never()).deleteIfOwnedBy(any(), any())

        stranger.status = AccountStatus.DELETED
        savesWithId(2L)
        whenever(devices.findAllByAccountId(10L)).thenReturn(emptyList())
        service.register(10L, command(id = "install-new-2"))
        // Released only while it still belongs to the deleted member.
        verify(devices).deleteIfOwnedBy(1L, 20L)
    }

    @Test
    fun keepsTheNewestTenInstallations() {
        activeAccount()
        savesWithId(100L)
        val owned = (1L..11L).map { device(it, "install-%04d".format(it), registeredAt = now.minusDays(20 - it)) }
        whenever(devices.findAllByAccountId(10L)).thenReturn(owned)

        service.register(10L, command(id = "install-0011"))

        // Each evicted row is deleted only while it still belongs to this member, so an installation
        // another member claimed in the meantime is left alone.
        verify(devices).deleteIfOwnedBy(1L, 10L)
        verify(devices, never()).deleteIfOwnedBy(org.mockito.kotlin.eq(2L), any())
    }

    @Test
    fun aConcurrentRegistrationAsksTheAppToRetry() {
        activeAccount()
        whenever(devices.saveAndFlush(any<NotificationDevice>())).thenThrow(DataIntegrityViolationException("duplicate"))

        assertThatThrownBy { service.register(10L, command()) }.isInstanceOf(OptimisticLockingFailureException::class.java)
    }

    @Test
    fun refusesBadInputWithoutEchoingItAndInactiveAccounts() {
        assertThatThrownBy { service.register(10L, command(id = "../admin")) }.hasMessage("Invalid installation ID")
        assertThatThrownBy { service.register(10L, command(token = "  ")) }.hasMessage("Invalid push token")
        assertThatThrownBy { service.register(10L, command(token = "not-an-expo-token")) }
            .hasMessageNotContaining("not-an-expo-token")
        assertThatThrownBy { service.register(10L, command(appVersion = "1.2.3.4")) }.hasMessage("Invalid app version")
        // Longer than the VARCHAR(20) column: a validation error, not a misleading conflict.
        assertThatThrownBy { service.register(10L, command(appVersion = "1234567.1.1")) }.hasMessage("Invalid app version")

        whenever(accounts.findForCrewJoin(10L)).thenReturn(Optional.of(Account(id = 10L, status = AccountStatus.SUSPENDED)))
        assertThatThrownBy { service.register(10L, command()) }.isInstanceOf(ForbiddenException::class.java)
    }

    @Test
    fun normalisesApnsTokensAndUnregistersOnlyOwnedInstallations() {
        assertThat(NotificationDevice.Provider.APNS.normalize("AB".repeat(32))).isEqualTo("ab".repeat(32))
        assertThat(NotificationDevice.Provider.EXPO.normalize("ExponentPushToken[Ab]")).isEqualTo("ExponentPushToken[Ab]")

        service.unregister(10L, "install-0001")
        verify(devices).deleteOwned("install-0001", 10L)
    }
}
