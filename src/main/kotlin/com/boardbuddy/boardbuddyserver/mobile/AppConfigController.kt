package com.boardbuddy.boardbuddyserver.mobile

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.notification.application.PushSettings
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Public, unauthenticated release policy for native clients: forced/soft update versions and a
 * maintenance banner, plus whether this server sends mobile push, so the app asks for permission and
 * registers a push token only when it does. Feature gates stay in `GET /api/feature-flags`.
 */
@RestController
@EnableConfigurationProperties(MobileAppProperties::class)
class AppConfigController(properties: MobileAppProperties, push: PushSettings) {

    /** Properties are fixed for the process lifetime, so the policy is resolved (and warned about) once. */
    private val config = AppConfig.from(properties, push.active)

    @GetMapping("/api/app-config")
    fun get(): ResponseEntity<ApiResponse<AppConfig>> = ResponseEntity.ok()
        .cacheControl(CacheControl.maxAge(60, TimeUnit.SECONDS).cachePublic())
        .body(ApiResponse.success(200, "App config retrieved", config))

    data class AppConfig(
        val ios: PlatformPolicy,
        val android: PlatformPolicy,
        val maintenance: Maintenance,
        val pushEnabled: Boolean
    ) {
        companion object {
            fun from(properties: MobileAppProperties, pushEnabled: Boolean) = AppConfig(
                ios = PlatformPolicy.from("ios", properties.ios),
                android = PlatformPolicy.from("android", properties.android),
                maintenance = Maintenance(
                    active = properties.maintenance.active,
                    message = properties.maintenance.message.trim().ifEmpty { null }
                ),
                pushEnabled = pushEnabled
            )
        }
    }

    data class PlatformPolicy(
        val minimumVersion: String?,
        val latestVersion: String?,
        val storeUrl: String?
    ) {
        companion object {
            private val log = LoggerFactory.getLogger(PlatformPolicy::class.java)
            private val VERSION = Regex("""\d{1,6}(\.\d{1,6}){0,2}""")

            /**
             * Malformed or inconsistent values are dropped rather than forcing every client to update:
             * a forced minimum needs a usable store URL and must not exceed the latest version.
             */
            fun from(name: String, platform: MobileAppProperties.Platform): PlatformPolicy {
                val storeUrl = storeUrl(name, platform.storeUrl)
                val latest = version(name, "latestVersion", platform.latestVersion)
                var minimum = version(name, "minimumVersion", platform.minimumVersion)
                if (minimum != null && latest != null && compare(minimum, latest) > 0) {
                    log.warn("Ignoring {} minimumVersion {} because it is above latestVersion {}", name, minimum, latest)
                    minimum = null
                }
                if (minimum != null && storeUrl == null) {
                    log.warn("Ignoring {} minimumVersion {} because no valid storeUrl is configured", name, minimum)
                    minimum = null
                }
                return PlatformPolicy(minimum, latest, storeUrl)
            }

            private fun version(name: String, field: String, raw: String): String? {
                val value = raw.trim().ifEmpty { return null }
                if (VERSION.matches(value)) return value
                log.warn("Ignoring malformed {} {}: {}", name, field, value)
                return null
            }

            private fun storeUrl(name: String, raw: String): String? {
                val value = raw.trim().ifEmpty { return null }
                val uri = runCatching { URI(value) }.getOrNull()
                if (uri != null && uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()) return value
                log.warn("Ignoring {} storeUrl because it is not an absolute https URL", name)
                return null
            }

            /** Numeric comparison; missing segments count as 0, so 2 == 2.0 == 2.0.0. */
            internal fun compare(left: String, right: String): Int {
                val a = left.split('.').map { it.toLong() }
                val b = right.split('.').map { it.toLong() }
                for (i in 0 until maxOf(a.size, b.size)) {
                    val diff = a.getOrElse(i) { 0L }.compareTo(b.getOrElse(i) { 0L })
                    if (diff != 0) return diff
                }
                return 0
            }
        }
    }

    data class Maintenance(val active: Boolean, val message: String?)
}
