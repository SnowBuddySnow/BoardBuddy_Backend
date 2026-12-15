package com.boardbuddy.boardbuddyserver.notification.infrastructure

import com.boardbuddy.boardbuddyserver.notification.domain.NotificationDevice
import org.springframework.data.jpa.repository.JpaRepository

interface NotificationDeviceRepository : JpaRepository<NotificationDevice, Long> {
    fun findByInstallationId(installationId: String): NotificationDevice?
    fun findByProviderAndPushToken(provider: NotificationDevice.Provider, pushToken: String): NotificationDevice?
    fun findAllByAccountId(accountId: Long): List<NotificationDevice>
}
