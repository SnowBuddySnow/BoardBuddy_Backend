package com.boardbuddy.boardbuddyserver.common.config

import org.springframework.boot.context.properties.ConfigurationProperties

/** Fail closed. Reopening season-house access is a separately reviewed release decision. */
@ConfigurationProperties(prefix = "boardbuddy.features")
class FeatureAvailabilityProperties(
    var seasonHouseReservationsEnabled: Boolean = false
)
