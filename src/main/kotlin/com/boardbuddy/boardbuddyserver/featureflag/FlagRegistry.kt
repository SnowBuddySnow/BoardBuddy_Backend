package com.boardbuddy.boardbuddyserver.featureflag

import java.time.LocalDate

enum class FlagKind { RELEASE, OPS }
enum class FlagSource { DEFAULT, ROW, RETIRED }

data class FlagDefinition(
    val key: String,
    val kind: FlagKind,
    val clientVisible: Boolean = false,
    val owner: String? = null,
    val ticket: Long? = null,
    val removeBy: String? = null
)

data class RetiredFlag(
    val key: String,
    @param:com.fasterxml.jackson.annotation.JsonProperty("final")
    @get:com.fasterxml.jackson.annotation.JsonProperty("final")
    val finalValue: Boolean,
    val clientVisible: Boolean = false
)

data class FlagRegistryDocument(val active: List<FlagDefinition>, val retired: List<RetiredFlag>)
data class FlagValue(val enabled: Boolean, val source: FlagSource)

class FlagRegistry(val document: FlagRegistryDocument, private val releaseDefault: Boolean) {
    val active = document.active.associateBy { it.key }
    val retired = document.retired.associateBy { it.key }

    init {
        val keys = document.active.map { it.key } + document.retired.map { it.key }
        require(keys.distinct().size == keys.size) { "Duplicate or reused feature flag key" }
        require(keys.all { it.length <= 64 && it.matches(Regex("^[a-z][a-z0-9]*(-[a-z0-9]+)*$")) }) {
            "Invalid feature flag key"
        }
        document.active.forEach {
            require(it.kind != FlagKind.OPS || !it.clientVisible) { "OPS flags cannot be public: ${it.key}" }
            if (it.kind == FlagKind.RELEASE) {
                require(!it.owner.isNullOrBlank() && it.ticket != null && it.ticket > 0 && it.removeBy != null) {
                    "Missing RELEASE metadata: ${it.key}"
                }
                LocalDate.parse(it.removeBy)
            }
        }
    }

    fun defaultValue(key: String): Boolean = when (requireActive(key).kind) {
        FlagKind.OPS -> true
        FlagKind.RELEASE -> releaseDefault
    }

    fun requireActive(key: String): FlagDefinition = active[key]
        ?: throw FlagException(404, "FEATURE_FLAG_NOT_FOUND")

    fun resolve(key: String, rows: Map<String, Boolean>): FlagValue {
        retired[key]?.let { return FlagValue(it.finalValue, FlagSource.RETIRED) }
        requireActive(key)
        return rows[key]?.let { FlagValue(it, FlagSource.ROW) }
            ?: FlagValue(defaultValue(key), FlagSource.DEFAULT)
    }

    fun publicValues(rows: Map<String, Boolean>): Map<String, Boolean> = buildMap {
        active.values.filter { it.clientVisible }.forEach { put(it.key, resolve(it.key, rows).enabled) }
        retired.values.filter { it.clientVisible }.forEach { put(it.key, it.finalValue) }
    }
}

class FlagException(val status: Int, val errorCode: String) : RuntimeException(errorCode)

object OpsFlags {
    const val SMS_VERIFICATION = "sms-verification"
    const val EVENT_CONSENT_EXPIRATION = "event-consent-expiration"
}

object ReleaseFlags {
    const val SEASON_GUEST_SELF_BOOKING = "season-guest-self-booking"
    const val CLEANING_DRAW = "cleaning-draw"
    const val SEASON_LATE_APPLICATION = "season-late-application"
    /** Sign in with Apple in the app and on the Web (#158). Apple also needs APPLE_SIGN_IN_AUDIENCES. */
    const val APPLE_SIGN_IN = "apple-sign-in"
}
