package com.boardbuddy.boardbuddyserver.notification.application

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationDevice
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationDeviceRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime

/**
 * Registers native app installations for MOBILE_PUSH. Delivery is not wired yet; this only keeps
 * an accurate installation → account → token mapping so a sender can be added without client changes.
 */
@Service
class NotificationDeviceService(
    private val devices: NotificationDeviceRepository,
    private val accounts: AccountRepository,
    private val clock: Clock
) {

    /**
     * Idempotent upsert. An installation follows whoever last signed in on it, and a token that
     * moved to a new installation (reinstall) is released from the old one.
     */
    @Transactional
    fun register(accountId: Long, command: RegisterCommand): Device {
        require(INSTALLATION_ID.matches(command.installationId)) { "Invalid installation ID" }
        require(command.provider.accepts(command.pushToken)) { "Push token does not match provider ${command.provider}" }
        val appVersion = command.appVersion?.trim()?.ifEmpty { null }
        require(appVersion == null || APP_VERSION.matches(appVersion)) { "Invalid app version" }

        val now = LocalDateTime.now(clock)
        val account = accounts.getReferenceById(accountId)
        devices.findByProviderAndPushToken(command.provider, command.pushToken)
            ?.takeIf { it.installationId != command.installationId }
            ?.let { devices.delete(it); devices.flush() }

        val device = devices.findByInstallationId(command.installationId)
            ?.apply { reassign(account, command.platform, command.provider, command.pushToken, appVersion, now) }
            ?: NotificationDevice(
                account = account,
                installationId = command.installationId,
                platform = command.platform,
                provider = command.provider,
                pushToken = command.pushToken,
                appVersion = appVersion,
                registeredAt = now
            )
        return Device.from(devices.save(device))
    }

    /** Idempotent: unknown installations and installations owned by another account are ignored. */
    @Transactional
    fun unregister(accountId: Long, installationId: String) {
        devices.findByInstallationId(installationId)
            ?.takeIf { it.account.id == accountId }
            ?.let(devices::delete)
    }

    data class RegisterCommand(
        val installationId: String,
        val platform: NotificationDevice.Platform,
        val provider: NotificationDevice.Provider,
        val pushToken: String,
        val appVersion: String?
    )

    data class Device(
        val installationId: String,
        val platform: NotificationDevice.Platform,
        val provider: NotificationDevice.Provider,
        val appVersion: String?,
        val registeredAt: LocalDateTime
    ) {
        companion object {
            fun from(device: NotificationDevice) = Device(
                device.installationId, device.platform, device.provider, device.appVersion, device.registeredAt
            )
        }
    }

    private companion object {
        val INSTALLATION_ID = Regex("""^[A-Za-z0-9-]{8,64}$""")
        val APP_VERSION = Regex("""^\d+(\.\d+){0,2}$""")
    }
}
