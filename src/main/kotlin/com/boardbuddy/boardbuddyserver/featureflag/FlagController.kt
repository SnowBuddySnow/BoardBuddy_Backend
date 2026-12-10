package com.boardbuddy.boardbuddyserver.featureflag

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

@RestController
class FlagController(private val flags: FeatureFlags, private val operator: FlagOperatorService) {
    @GetMapping("/api/feature-flags")
    fun publicFlags(): ResponseEntity<Map<String, Map<String, Boolean>>> = ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(mapOf("flags" to flags.registry.publicValues(flags.cache.get().rows)))

    @GetMapping("/api/operator/feature-flags")
    fun list(@CurrentAccount actor: Long) = operator.list(actor)

    @GetMapping("/api/operator/feature-flags/{key}/audit-logs")
    fun audit(@CurrentAccount actor: Long, @PathVariable key: String,
        @RequestParam(defaultValue = "200") limit: Int
    ) = mapOf("auditLogs" to operator.audit(actor, key, limit))

    @PutMapping("/api/operator/feature-flags/{key}")
    fun change(@CurrentAccount actor: Long, @PathVariable key: String,
        @Valid @RequestBody request: ChangeRequest
    ) = operator.change(actor, key, request.enabled!!, request.expectedEnabled!!, request.reason)

    data class ChangeRequest(
        @field:NotNull val enabled: Boolean?,
        @field:NotNull val expectedEnabled: Boolean?,
        val reason: String
    )
}
