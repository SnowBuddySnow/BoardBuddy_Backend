package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.event.application.EventGuestVerificationService
import jakarta.validation.Valid
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class EventGuestVerificationController(private val service: EventGuestVerificationService) {
    @GetMapping("/api/dashboard/events/{eventId}/guest-verification")
    fun settings(@CurrentAccount accountId: Long, @PathVariable eventId: Long): ApiResponse<EventGuestVerificationService.Settings> =
        ApiResponse.success(200, "Guest verification settings", service.settings(accountId, eventId))

    @PostMapping("/api/dashboard/events/{eventId}/guest-verification/link")
    fun issue(@CurrentAccount accountId: Long, @PathVariable eventId: Long,
              @Valid @RequestBody(required = false) request: IssueRequest?): ResponseEntity<ApiResponse<EventGuestVerificationService.IssuedLink>> =
        privateResponse("Guest verification link issued", service.issue(accountId, eventId, request?.optionalQuestion))

    @DeleteMapping("/api/dashboard/events/{eventId}/guest-verification/link")
    fun revoke(@CurrentAccount accountId: Long, @PathVariable eventId: Long): ResponseEntity<Void> {
        service.revoke(accountId, eventId)
        return ResponseEntity.noContent().build()
    }

    @PostMapping("/api/public/event-guest-verification/preview")
    fun preview(@Valid @RequestBody request: PreviewRequest): ResponseEntity<ApiResponse<EventGuestVerificationService.Preview>> =
        privateResponse("Event guest preview", service.preview(request.linkToken))

    @PostMapping("/api/public/event-guest-verification/phone")
    fun start(@Valid @RequestBody request: StartRequest): ResponseEntity<ApiResponse<PhoneVerificationService.ChallengeStarted>> =
        privateResponse("Verification code sent", service.start(request.linkToken, request.phoneNumber, request.receiptCode))

    @PostMapping("/api/public/event-guest-verification/phone/confirm")
    fun confirm(@Valid @RequestBody request: ConfirmRequest): ResponseEntity<ApiResponse<EventGuestVerificationService.VerifiedPhone>> =
        privateResponse("Event guest phone verified", service.confirm(request.linkToken, request.challengeId, request.code, request.receiptCode))

    private fun <T> privateResponse(message: String, data: T): ResponseEntity<ApiResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(200, message, data))

    data class PreviewRequest(@field:Size(max = 43) val linkToken: String)
    data class IssueRequest(@field:Size(max = 160) val optionalQuestion: String? = null)
    data class StartRequest(
        @field:Size(max = 43) val linkToken: String? = null,
        @field:Size(max = 11) val receiptCode: String? = null,
        @field:Size(max = 32) val phoneNumber: String
    )
    data class ConfirmRequest(
        @field:Size(max = 43) val linkToken: String? = null,
        @field:Size(max = 11) val receiptCode: String? = null,
        @field:Size(max = 36) val challengeId: String,
        @field:Pattern(regexp = "[0-9]{6}") val code: String
    )
}
