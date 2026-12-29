package com.boardbuddy.boardbuddyserver.developer.ui

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.application.CrewAdminService
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.developer.application.DeveloperAccessService
import com.boardbuddy.boardbuddyserver.developer.application.DeveloperOperationsService
import com.boardbuddy.boardbuddyserver.developer.application.DeveloperOperationsService.UserChange
import com.boardbuddy.boardbuddyserver.developer.domain.DeveloperScope
import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/developer/agent-grants")
class DeveloperAgentGrantController(private val access: DeveloperAccessService) {
    @PostMapping
    fun issue(auth: Authentication, @Valid @RequestBody r: GrantRequest) =
        ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(ApiResponse.success(201, "Agent grant issued; save token now",
            access.issue(auth, r.agentName, r.scopes, r.expiresInMinutes, r.reason)))

    @GetMapping
    fun list(auth: Authentication) = ok(access.list(auth))

    @PostMapping("/{grantId}/revoke")
    fun revoke(auth: Authentication, @PathVariable grantId: String, @Valid @RequestBody r: ReasonRequest) =
        ok(access.revoke(auth, grantId, r.reason))

    data class GrantRequest(
        @field:NotBlank @field:Size(max = 100) val agentName: String,
        @field:NotEmpty val scopes: Set<DeveloperScope>,
        // The service applies the shorter limit to every grant that is not MONITOR_READ alone.
        @field:Min(1) @field:Max(DeveloperScope.MAX_MONITOR_GRANT_MINUTES.toLong()) val expiresInMinutes: Int = 60,
        @field:NotBlank @field:Size(min = 3, max = 500) val reason: String
    )
}


private fun <T> ok(value: T): ResponseEntity<ApiResponse<T>> =
    ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(200, "Developer operation completed", value))
