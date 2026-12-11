package com.boardbuddy.boardbuddyserver.featureflag

import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.config.FeatureAvailabilityProperties
import com.boardbuddy.boardbuddyserver.crew.application.SchoolManagementDeveloperAccess
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/** Developer-only inventory of existing deployment controls; no secrets or writes. */
@RestController
class DeveloperControlsController(
    private val access: SchoolManagementDeveloperAccess,
    private val availability: FeatureAvailabilityProperties,
    private val auth: FoundationAuthProperties,
    @Value("\${boardbuddy.feature-flags.environment:local}") private val environment: String,
    @Value("\${boardbuddy.features.crew-school-verification-enforced:false}") private val crewSchoolVerification: Boolean,
    @Value("\${boardbuddy.features.event-guest-verification-enabled:false}") private val eventGuestVerification: Boolean,
    @Value("\${boardbuddy.school-management.import-enabled:false}") private val schoolImport: Boolean,
    @Value("\${boardbuddy.background-jobs.enabled:true}") private val backgroundJobs: Boolean
) {
    @GetMapping("/api/operator/developer-controls")
    fun snapshot(@CurrentAccount actor: Long): ResponseEntity<Snapshot> {
        if (!access.isDeveloper(actor)) throw FlagException(403, "OPERATOR_ACCESS_REQUIRED")
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Snapshot(environment, Settings(
            seasonHouseReservations = availability.seasonHouseReservationsEnabled,
            crewSchoolVerification = crewSchoolVerification,
            eventGuestVerification = eventGuestVerification,
            schoolImport = schoolImport,
            phoneVerificationRequired = auth.phoneVerification.isRequired,
            smsTransport = auth.phoneVerification.solapi.isEnabled,
            schoolEmailTransport = auth.schoolEmailVerification.smtp.isEnabled,
            backgroundJobs = backgroundJobs
        )))
    }

    data class Snapshot(val environment: String, val settings: Settings)
    data class Settings(
        val seasonHouseReservations: Boolean,
        val crewSchoolVerification: Boolean,
        val eventGuestVerification: Boolean,
        val schoolImport: Boolean,
        val phoneVerificationRequired: Boolean,
        val smsTransport: Boolean,
        val schoolEmailTransport: Boolean,
        val backgroundJobs: Boolean
    )
}
