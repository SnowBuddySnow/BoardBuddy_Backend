package com.boardbuddy.boardbuddyserver.notification.application

import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationDevice
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationDeviceRepository
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDateTime
import java.util.Base64
import java.util.HexFormat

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
    private val random = SecureRandom()

    /**
     * Idempotent upsert. An installation follows whoever last signed in on it, and a token that
     * moved to a new installation of the same member (reinstall) is released from the old one.
     *
     * A token held by another member's installation is not taken over ([PushTokenInUseException]).
     *
     * The first registration of an installation issues a secret that only the app keeps. Every later
     * registration of that installation must present it, so knowing an installation ID is not enough
     * to move someone else's device to another account.
     *
     * The account row is locked first. That serializes registrations for one account and orders them
     * against account erasure, which takes the same lock before deleting devices, so a registration
     * cannot recreate a device for an account that was erased while the request was in flight.
     */
    @Transactional
    fun register(accountId: Long, command: RegisterCommand): Device {
        // Messages never repeat the submitted values: a push token must not end up in a response or log.
        require(INSTALLATION_ID.matches(command.installationId)) { "Invalid installation ID" }
        val rawToken = command.pushToken.trim()
        require(rawToken.isNotEmpty() && rawToken.length <= MAX_TOKEN_LENGTH) { "Invalid push token" }
        require(command.provider.accepts(rawToken)) { "Push token does not match provider ${command.provider}" }
        val pushToken = command.provider.normalize(rawToken)
        val appVersion = command.appVersion?.trim()?.ifEmpty { null }
        require(appVersion == null || (appVersion.length <= MAX_APP_VERSION_LENGTH && APP_VERSION.matches(appVersion))) { "Invalid app version" }

        val now = LocalDateTime.now(clock)
        val account = accounts.findForCrewJoin(accountId)
            .filter { it.status != AccountStatus.DELETED && it.status != AccountStatus.SUSPENDED }
            .orElseThrow { ForbiddenException("An active account is required") }

        val existing = devices.findByInstallationId(command.installationId)
        if (existing != null && !matches(command.installationSecret, existing.secretHash)) {
            throw InstallationSecretMismatchException()
        }
        devices.findByProviderAndPushToken(command.provider, pushToken)
            ?.takeIf { it.installationId != command.installationId }
            ?.let { holder ->
                // A token moves to a new installation only within one member (a reinstall), or away from
                // an account that can no longer use it. Taking another member's token would need proof
                // of the device that only a push sender can give, so it is refused.
                val holderStatus = holder.account.status
                if (holder.account.id != account.id && holderStatus != AccountStatus.DELETED && holderStatus != AccountStatus.SUSPENDED) {
                    throw PushTokenInUseException()
                }
                devices.deleteIfOwnedBy(holder.id!!, holder.account.id!!)
                devices.flush()
            }

        var issuedSecret: String? = null
        val device = existing
            ?.apply { reassign(account, command.platform, command.provider, pushToken, appVersion, now) }
            ?: NotificationDevice(
                account = account,
                installationId = command.installationId,
                platform = command.platform,
                provider = command.provider,
                pushToken = pushToken,
                secretHash = newSecret().also { issuedSecret = it }.let(::hash),
                appVersion = appVersion,
                registeredAt = now
            )
        val saved = try {
            devices.saveAndFlush(device)
        } catch (ex: DataIntegrityViolationException) {
            // Another account registered the same installation or token concurrently. Ask the app to retry.
            throw OptimisticLockingFailureException("Notification device changed concurrently", ex)
        }
        evictBeyondLimit(account.id!!, saved.id!!)
        return Device.from(saved, issuedSecret)
    }

    /** Idempotent: unknown installations and installations owned by another account are ignored. */
    @Transactional
    fun unregister(accountId: Long, installationId: String) {
        devices.deleteOwned(installationId, accountId)
    }

    /** Keeps the newest [MAX_DEVICES_PER_ACCOUNT] installations; older ones are usually long gone. */
    private fun evictBeyondLimit(accountId: Long, keepId: Long) {
        val owned = devices.findAllByAccountId(accountId)
        if (owned.size <= MAX_DEVICES_PER_ACCOUNT) return
        val stale = owned
            .filter { it.id != keepId }
            .sortedWith(compareBy<NotificationDevice> { it.registeredAt }.thenBy { it.id })
            .take(owned.size - MAX_DEVICES_PER_ACCOUNT)
        stale.forEach { devices.deleteIfOwnedBy(it.id!!, accountId) }
    }

    private fun newSecret(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

    private fun hash(secret: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.UTF_8)))

    private fun matches(presented: String?, expectedHash: String): Boolean {
        if (presented.isNullOrBlank() || presented.length > MAX_SECRET_LENGTH) return false
        return MessageDigest.isEqual(hash(presented).toByteArray(), expectedHash.lowercase().toByteArray())
    }

    data class RegisterCommand(
        val installationId: String,
        val platform: NotificationDevice.Platform,
        val provider: NotificationDevice.Provider,
        val pushToken: String,
        val appVersion: String?,
        val installationSecret: String? = null
    )

    data class Device(
        val installationId: String,
        val platform: NotificationDevice.Platform,
        val provider: NotificationDevice.Provider,
        val appVersion: String?,
        val registeredAt: LocalDateTime,
        /** Present only on the registration that created the installation. The app must keep it. */
        val installationSecret: String? = null
    ) {
        companion object {
            fun from(device: NotificationDevice, issuedSecret: String? = null) = Device(
                device.installationId, device.platform, device.provider, device.appVersion, device.registeredAt, issuedSecret
            )
        }
    }

    companion object {
        const val MAX_DEVICES_PER_ACCOUNT = 10
        private const val MAX_TOKEN_LENGTH = 255
        private const val MAX_SECRET_LENGTH = 128
        private val INSTALLATION_ID = Regex("""^[A-Za-z0-9-]{8,64}$""")
        /** The app_version column is VARCHAR(20); each part is bounded so no valid version can overflow it. */
        private const val MAX_APP_VERSION_LENGTH = 20
        private val APP_VERSION = Regex("""^\d{1,6}(\.\d{1,6}){0,2}$""")
    }
}

/** The app should forget its installation ID and secret, then register as a new installation. */
class InstallationSecretMismatchException : RuntimeException("This installation is registered with a different secret") {
    val code = "INSTALLATION_SECRET_MISMATCH"
}

/**
 * The push token is registered to another member's installation. The app keeps working without push;
 * the message never says which account holds the token.
 */
class PushTokenInUseException : RuntimeException("This push token is registered to another installation") {
    val code = "PUSH_TOKEN_IN_USE"
}
