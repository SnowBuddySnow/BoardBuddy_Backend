package com.boardbuddy.boardbuddyserver.mobile

import com.boardbuddy.boardbuddyserver.notification.application.PushSettings
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AppConfigControllerTest {

    private fun controller(properties: MobileAppProperties, push: PushSettings = PushSettings(false, "")) =
        AppConfigController(properties, push)

    @Test
    fun pushIsReportedOnlyWhenTheServerCanSendIt() {
        fun reported(enabled: Boolean, token: String) =
            controller(MobileAppProperties(), PushSettings(enabled, token)).get().body!!.data!!.pushEnabled

        assertThat(reported(enabled = true, token = "synthetic-token")).isTrue()
        assertThat(reported(enabled = true, token = " ")).isFalse()
        assertThat(reported(enabled = false, token = "synthetic-token")).isFalse()
    }

    @Test
    fun configuredPolicyIsReturnedPerPlatform() {
        val properties = MobileAppProperties(
            ios = MobileAppProperties.Platform("1.2.0", "1.4.1", "https://apps.apple.com/app/id1"),
            android = MobileAppProperties.Platform(" 1.1 ", "1.4", "https://play.google.com/store/apps/details?id=kr.boardbuddy"),
            maintenance = MobileAppProperties.Maintenance(true, " 점검 중입니다 ")
        )

        val config = controller(properties).get().body!!.data!!

        assertThat(config.ios).isEqualTo(
            AppConfigController.PlatformPolicy("1.2.0", "1.4.1", "https://apps.apple.com/app/id1")
        )
        assertThat(config.android.minimumVersion).isEqualTo("1.1")
        assertThat(config.maintenance).isEqualTo(AppConfigController.Maintenance(true, "점검 중입니다"))
    }

    @Test
    fun emptyOrMalformedValuesImposeNoRequirement() {
        val properties = MobileAppProperties(
            ios = MobileAppProperties.Platform("", "v2", "http://insecure.example"),
            android = MobileAppProperties.Platform("1.2.3.4", "latest", "")
        )

        val config = controller(properties).get().body!!.data!!

        assertThat(config.ios).isEqualTo(AppConfigController.PlatformPolicy(null, null, null))
        assertThat(config.android).isEqualTo(AppConfigController.PlatformPolicy(null, null, null))
        assertThat(config.maintenance).isEqualTo(AppConfigController.Maintenance(false, null))
    }

    @Test
    fun inconsistentPolicyNeverForcesAnUnreachableUpdate() {
        val properties = MobileAppProperties(
            // Minimum above latest: the forced update is dropped, the soft update stays.
            ios = MobileAppProperties.Platform("2.0", "1.9.9", "https://apps.apple.com/app/id1"),
            // No usable store URL: there is nowhere to send the user, so nothing is forced.
            android = MobileAppProperties.Platform("1.0", "1.1", "https://")
        )

        val config = controller(properties).get().body!!.data!!

        assertThat(config.ios).isEqualTo(AppConfigController.PlatformPolicy(null, "1.9.9", "https://apps.apple.com/app/id1"))
        assertThat(config.android).isEqualTo(AppConfigController.PlatformPolicy(null, "1.1", null))
    }

    @Test
    fun versionsCompareNumerically() {
        assertThat(AppConfigController.PlatformPolicy.compare("1.10", "1.9")).isPositive()
        assertThat(AppConfigController.PlatformPolicy.compare("2", "2.0.0")).isZero()
        assertThat(AppConfigController.PlatformPolicy.compare("1.2.3", "1.3")).isNegative()
    }
}
