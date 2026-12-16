package com.boardbuddy.boardbuddyserver.notification.ui

import com.boardbuddy.boardbuddyserver.account.application.AccountDeletionService
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationDeviceRepository
import com.boardbuddy.boardbuddyserver.support.IntegrationMySql
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@SpringBootTest
@AutoConfigureMockMvc
class NotificationDeviceIntegrationTest {

    companion object {
        private val mysql = IntegrationMySql("notification_devices")

        @JvmStatic
        @DynamicPropertySource
        fun mysqlProperties(registry: DynamicPropertyRegistry) {
            mysql.register(registry)
        }
    }

    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var jwtService: FoundationJwtService
    @Autowired private lateinit var accounts: AccountRepository
    @Autowired private lateinit var devices: NotificationDeviceRepository
    @Autowired private lateinit var accountDeletion: AccountDeletionService

    private fun bearer(account: Account) = "Bearer ${jwtService.generateAccessToken(account.id)}"

    private fun register(account: Account?, installationId: String, token: String, provider: String = "EXPO") =
        mockMvc.perform(
            put("/api/notifications/devices/$installationId")
                .apply { if (account != null) header("Authorization", bearer(account)) }
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"platform":"IOS","provider":"$provider","pushToken":"$token","appVersion":"1.0.0"}""")
        )

    @Test
    fun installationsFollowTheSignedInAccountAndAreRemovedOnUnregisterAndErasure() {
        val first = accounts.save(Account(status = AccountStatus.ACTIVE))
        val second = accounts.save(Account(status = AccountStatus.ACTIVE))
        val installation = "install-0001-aaaa"

        register(null, installation, "ExponentPushToken[anon]").andExpect(status().isUnauthorized)
        register(first, installation, "not-an-expo-token").andExpect(status().isBadRequest)
        register(first, "bad id!", "ExponentPushToken[a]").andExpect(status().isBadRequest)

        register(first, installation, "ExponentPushToken[token-a]")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.installationId").value(installation))
            .andExpect(jsonPath("$.data.pushToken").doesNotExist())
        register(first, installation, "ExponentPushToken[token-a]").andExpect(status().isOk)
        assertThat(devices.findAllByAccountId(first.id!!)).hasSize(1)

        // Another account signs in on the same installation: the device moves with it.
        register(second, installation, "ExponentPushToken[token-b]").andExpect(status().isOk)
        assertThat(devices.findAllByAccountId(first.id!!)).isEmpty()
        assertThat(devices.findAllByAccountId(second.id!!).single().pushToken).isEqualTo("ExponentPushToken[token-b]")

        // Reinstall: the same token arrives under a new installation ID and leaves the old row.
        val reinstall = "install-0002-bbbb"
        register(second, reinstall, "ExponentPushToken[token-b]").andExpect(status().isOk)
        assertThat(devices.findByInstallationId(installation)).isNull()
        assertThat(devices.findByInstallationId(reinstall)).isNotNull()

        // Unregister is owner-only and idempotent.
        mockMvc.perform(delete("/api/notifications/devices/$reinstall").header("Authorization", bearer(first)))
            .andExpect(status().isOk)
        assertThat(devices.findByInstallationId(reinstall)).isNotNull()
        mockMvc.perform(delete("/api/notifications/devices/$reinstall").header("Authorization", bearer(second)))
            .andExpect(status().isOk)
        mockMvc.perform(delete("/api/notifications/devices/$reinstall").header("Authorization", bearer(second)))
            .andExpect(status().isOk)
        assertThat(devices.findAllByAccountId(second.id!!)).isEmpty()

        // Tokens and installation IDs are case-sensitive: values that differ only in case are distinct devices.
        register(first, "install-0003-cccc", "ExponentPushToken[Token-D]").andExpect(status().isOk)
        register(first, "INSTALL-0003-CCCC", "ExponentPushToken[token-d]").andExpect(status().isOk)
        assertThat(devices.findAllByAccountId(first.id!!).map { it.pushToken })
            .containsExactlyInAnyOrder("ExponentPushToken[Token-D]", "ExponentPushToken[token-d]")

        register(second, installation, "ExponentPushToken[token-c]").andExpect(status().isOk)
        accountDeletion.deleteForFreshSignup(second.id!!)
        assertThat(devices.findAllByAccountId(second.id!!)).isEmpty()
    }
}
