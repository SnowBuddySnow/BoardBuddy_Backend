package com.boardbuddy.boardbuddyserver.mobile

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Release policy for the native iOS and Android apps.
 *
 * Empty versions mean "no requirement", so the endpoint is safe before any app is published.
 * Versions use dotted numeric form (for example `1.2.0`); clients compare them numerically.
 */
@ConfigurationProperties(prefix = "boardbuddy.mobile")
class MobileAppProperties(
    var ios: Platform = Platform(),
    var android: Platform = Platform(),
    var maintenance: Maintenance = Maintenance()
) {
    class Platform(
        var minimumVersion: String = "",
        var latestVersion: String = "",
        var storeUrl: String = ""
    )

    class Maintenance(
        var active: Boolean = false,
        var message: String = ""
    )
}
