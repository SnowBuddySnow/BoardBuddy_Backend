package com.boardbuddy.boardbuddyserver.notification.infrastructure

import com.boardbuddy.boardbuddyserver.notification.domain.NotificationDevice
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface NotificationDeviceRepository : JpaRepository<NotificationDevice, Long> {
    fun findByInstallationId(installationId: String): NotificationDevice?
    fun findByProviderAndPushToken(provider: NotificationDevice.Provider, pushToken: String): NotificationDevice?
    fun findAllByAccountId(accountId: Long): List<NotificationDevice>

    /** Ownership is checked in the same statement so a stale sign-out cannot remove a reassigned installation. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from NotificationDevice device where device.installationId = :installationId and device.account.id = :accountId")
    fun deleteOwned(@Param("installationId") installationId: String, @Param("accountId") accountId: Long): Int

    /**
     * Deletes a row only while it still belongs to [accountId]. Rows read earlier in the transaction are
     * not locked, so another account may have claimed the installation in the meantime; that row is left alone.
     */
    @Modifying(flushAutomatically = true)
    @Query("delete from NotificationDevice device where device.id = :id and device.account.id = :accountId")
    fun deleteIfOwnedBy(@Param("id") id: Long, @Param("accountId") accountId: Long): Int
}
