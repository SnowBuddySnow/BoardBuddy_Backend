package com.boardbuddy.boardbuddyserver.notification.ui

import com.boardbuddy.boardbuddyserver.account.application.AccountDeletionService
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.domain.Account
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.notification.application.NotificationDeviceService
import com.boardbuddy.boardbuddyserver.notification.infrastructure.NotificationDeviceRepository
import com.jayway.jsonpath.JsonPath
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
import org.springframework.test.web.servlet.ResultActions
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

    /** Installation secrets the "app" received, replayed like the real client does. */
    private val secrets = mutableMapOf<String, String>()

    private fun register(
        account: Account?,
        installationId: String,
        token: String,
        provider: String = "EXPO",
        secret: String? = secrets[installationId]
    ): ResultActions = mockMvc.perform(
        put("/api/notifications/devices/$installationId")
            .apply { if (account != null) header("Authorization", bearer(account)) }
            .apply { if (secret != null) header("X-Installation-Secret", secret) }
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"platform":"IOS","provider":"$provider","pushToken":"$token","appVersion":"1.0.0"}""")
    ).andDo { result ->
        if (result.response.status == 200) {
            JsonPath.parse(result.response.contentAsString).read<String?>("$.data.installationSecret")
                ?.let { secrets[installationId] = it }
        }
    }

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
            .andExpect(jsonPath("$.data.installationSecret").isString)
            .andExpect(jsonPath("$.data.pushToken").doesNotExist())
        register(first, installation, "ExponentPushToken[token-a]")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.installationSecret").doesNotExist())
        assertThat(devices.findAllByAccountId(first.id!!)).hasSize(1)

        // Knowing the installation ID is not enough to take the device over.
        register(second, installation, "ExponentPushToken[token-x]", secret = null)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.data.errorCode").value("INSTALLATION_SECRET_MISMATCH"))
        register(second, installation, "ExponentPushToken[token-x]", secret = "guessed-secret").andExpect(status().isForbidden)
        assertThat(devices.findAllByAccountId(first.id!!)).hasSize(1)

        // Another account signs in on the same installation (the app holds the secret): the device moves with it.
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

        // The installation row was removed, so the old secret no longer applies and a new one is issued.
        secrets.remove(installation)
        register(second, installation, "ExponentPushToken[token-c]").andExpect(status().isOk)
        accountDeletion.deleteForFreshSignup(second.id!!)
        assertThat(devices.findAllByAccountId(second.id!!)).isEmpty()
    }

    @Test
    fun anotherMembersTokenCannotBeTakenOverUnderANewInstallation() {
        val owner = accounts.save(Account(status = AccountStatus.ACTIVE))
        val other = accounts.save(Account(status = AccountStatus.ACTIVE))
        register(owner, "install-0101-own", "ExponentPushToken[owned]").andExpect(status().isOk)

        // Knowing the token is not enough: the owner's installation stays, and nothing identifies it.
        register(other, "install-0102-new", "ExponentPushToken[owned]")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.data.errorCode").value("PUSH_TOKEN_IN_USE"))
            .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("owned"))))
        assertThat(devices.findByInstallationId("install-0101-own")!!.account.id).isEqualTo(owner.id)
        assertThat(devices.findByInstallationId("install-0102-new")).isNull()

        // A token left behind by a suspended account is released.
        owner.status = AccountStatus.SUSPENDED
        accounts.save(owner)
        register(other, "install-0102-new", "ExponentPushToken[owned]").andExpect(status().isOk)
        assertThat(devices.findByInstallationId("install-0101-own")).isNull()
        assertThat(devices.findByInstallationId("install-0102-new")!!.account.id).isEqualTo(other.id)
    }

    @Test
    fun apnsTokensIgnoreCaseAndValidationErrorsNeverEchoTheToken() {
        val account = accounts.save(Account(status = AccountStatus.ACTIVE))
        val upper = "AB".repeat(32)
        register(account, "install-apns-0001", upper, provider = "APNS").andExpect(status().isOk)
        register(account, "install-apns-0002", upper.lowercase(), provider = "APNS").andExpect(status().isOk)
        // One physical token, so the second installation took it over instead of adding a duplicate.
        assertThat(devices.findAllByAccountId(account.id!!).map { it.pushToken }).containsExactly(upper.lowercase())

        val secretToken = "ExponentPushToken[" + "s".repeat(300) + "]"
        val body = register(account, "install-long-0001", secretToken)
            .andExpect(status().isBadRequest)
            .andReturn().response.contentAsString
        assertThat(body).doesNotContain("sss")
        register(account, "install-long-0002", "not-a-token-${"q".repeat(20)}")
            .andExpect(status().isBadRequest)
            .andExpect { assertThat(it.response.contentAsString).doesNotContain("qqqq") }
    }

    @Test
    fun anAccountKeepsOnlyItsNewestInstallations() {
        val account = accounts.save(Account(status = AccountStatus.ACTIVE))
        val limit = NotificationDeviceService.MAX_DEVICES_PER_ACCOUNT
        repeat(limit + 2) { index ->
            register(account, "install-cap-%04d".format(index), "ExponentPushToken[cap-$index]").andExpect(status().isOk)
        }
        val kept = devices.findAllByAccountId(account.id!!).map { it.installationId }
        assertThat(kept).hasSize(limit)
        assertThat(kept).doesNotContain("install-cap-0000", "install-cap-0001")
        assertThat(kept).contains("install-cap-%04d".format(limit + 1))
    }
}
