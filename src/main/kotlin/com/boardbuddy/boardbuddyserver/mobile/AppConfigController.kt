package com.boardbuddy.boardbuddyserver.mobile

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.TimeUnit

/**
 * Public, unauthenticated release policy for native clients: forced/soft update versions and a
 * maintenance banner. Feature gates stay in `GET /api/feature-flags`.
 */
@RestController
@EnableConfigurationProperties(MobileAppProperties::class)
class AppConfigController(private val properties: MobileAppProperties) {

    @GetMapping("/api/app-config")
    fun get(): ResponseEntity<ApiResponse<AppConfig>> = ResponseEntity.ok()
        .cacheControl(CacheControl.maxAge(60, TimeUnit.SECONDS).cachePublic())
        .body(ApiResponse.success(200, "App config retrieved", AppConfig.from(properties)))

    data class AppConfig(
        val ios: PlatformPolicy,
        val android: PlatformPolicy,
        val maintenance: Maintenance
    ) {
        companion object {
            fun from(properties: MobileAppProperties) = AppConfig(
                ios = PlatformPolicy.from(properties.ios),
                android = PlatformPolicy.from(properties.android),
                maintenance = Maintenance(
                    active = properties.maintenance.active,
                    message = properties.maintenance.message.trim().ifEmpty { null }
                )
            )
        }
    }

    data class PlatformPolicy(
        val minimumVersion: String?,
        val latestVersion: String?,
        val storeUrl: String?
    ) {
        companion object {
            private val VERSION = Regex("""\d+(\.\d+){0,2}""")

            fun from(platform: MobileAppProperties.Platform) = PlatformPolicy(
                minimumVersion = version(platform.minimumVersion),
                latestVersion = version(platform.latestVersion),
                storeUrl = platform.storeUrl.trim().takeIf { it.startsWith("https://") }
            )

            /** Malformed values are dropped rather than forcing every client to update. */
            private fun version(raw: String): String? = raw.trim().takeIf { VERSION.matches(it) }
        }
    }

    data class Maintenance(val active: Boolean, val message: String?)
}
