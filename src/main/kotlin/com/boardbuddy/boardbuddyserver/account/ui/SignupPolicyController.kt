package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.SignupPolicyService
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.PositiveOrZero
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class SignupPolicyController(private val service: SignupPolicyService) {
    @GetMapping("/api/signup-policy")
    fun get(): ResponseEntity<ApiResponse<SignupPolicyService.Snapshot>> = response(service.get())

    @PatchMapping("/api/admin/signup-policy/{type}")
    fun update(
        @CurrentAccount accountId: Long,
        @PathVariable type: AccountType,
        @Valid @RequestBody request: UpdateRequest
    ): ResponseEntity<ApiResponse<SignupPolicyService.Snapshot>> =
        response(service.update(accountId, type, request.enabled!!, request.version))

    @PatchMapping("/api/admin/signup-policy/PHONE_070")
    fun updatePhone070(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: UpdateRequest
    ): ResponseEntity<ApiResponse<SignupPolicyService.Snapshot>> =
        response(service.updatePhone070(accountId, request.enabled!!, request.version))

    private fun response(policy: SignupPolicyService.Snapshot) = ResponseEntity.ok()
        .cacheControl(CacheControl.noStore())
        .body(ApiResponse.success(200, "Signup policy retrieved", policy))

    data class UpdateRequest(@field:NotNull val enabled: Boolean?, @field:PositiveOrZero val version: Long?)
}
