package com.boardbuddy.boardbuddyserver.mobile

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AppConfigControllerTest {

    @Test
    fun configuredPolicyIsReturnedPerPlatform() {
        val properties = MobileAppProperties(
            ios = MobileAppProperties.Platform("1.2.0", "1.4.1", "https://apps.apple.com/app/id1"),
            android = MobileAppProperties.Platform(" 1.1 ", "1.4", "https://play.google.com/store/apps/details?id=kr.boardbuddy"),
            maintenance = MobileAppProperties.Maintenance(true, " 점검 중입니다 ")
        )

        val config = AppConfigController(properties).get().body!!.data!!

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

        val config = AppConfigController(properties).get().body!!.data!!

        assertThat(config.ios).isEqualTo(AppConfigController.PlatformPolicy(null, null, null))
        assertThat(config.android).isEqualTo(AppConfigController.PlatformPolicy(null, null, null))
        assertThat(config.maintenance).isEqualTo(AppConfigController.Maintenance(false, null))
    }
}
