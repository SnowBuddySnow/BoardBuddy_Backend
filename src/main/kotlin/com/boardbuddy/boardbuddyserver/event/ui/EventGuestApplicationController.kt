package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.event.application.EventGuestApplicationService
import com.boardbuddy.boardbuddyserver.event.application.EventGuestApplicationService.ApplicationCommand
import com.boardbuddy.boardbuddyserver.event.application.EventGuestApplicationService.ApplicationView
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class EventGuestApplicationController(private val applications: EventGuestApplicationService) {
    data class AdmissionRequest(@field:Size(max = 43) val linkToken: String,
        @field:Size(max = 43) val proofToken: String,
        val action: com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService.Action = com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService.Action.JOIN)

    @PostMapping("/api/public/event-guest-applications/admission")
    fun admission(@Valid @RequestBody request: AdmissionRequest) =
        privateResponse(applications.admissionStatus(request.linkToken, request.proofToken, request.action))

    @PostMapping("/api/public/event-guest-applications")
    fun apply(@Valid @RequestBody request: ApplyRequest,
              @org.springframework.web.bind.annotation.RequestHeader(com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService.TICKET_HEADER, required = false) admissionTicket: String?) =
        privateResponse(applications.apply(request.command().copy(admissionTicket = admissionTicket)))

    @PostMapping("/api/public/event-guest-applications/lookup")
    fun lookup(@Valid @RequestBody request: AccessRequest) =
        privateResponse(applications.lookup(request.receiptCode, request.proofToken, request.linkToken))

    @PostMapping("/api/public/event-guest-applications/cancel")
    fun cancel(@Valid @RequestBody request: AccessRequest) =
        privateResponse(applications.cancel(request.receiptCode, request.proofToken, request.linkToken))

    @GetMapping("/api/dashboard/events/{eventId}/guest-applications")
    fun roster(@CurrentAccount accountId: Long, @PathVariable eventId: Long): ResponseEntity<ApiResponse<List<ApplicationView>>> =
        privateResponse(applications.roster(accountId, eventId))

    @PatchMapping("/api/dashboard/events/{eventId}/guest-applications/{receiptCode}")
    fun updateStatus(@CurrentAccount accountId: Long, @PathVariable eventId: Long, @PathVariable receiptCode: String,
                     @RequestBody request: UpdateRequest): ResponseEntity<ApiResponse<ApplicationView>> =
        privateResponse(applications.updateStatus(accountId, eventId, receiptCode, request.status))

    private fun <T> privateResponse(data: T): ResponseEntity<ApiResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(200, "Guest application", data))

    data class ApplyRequest(
        @field:Size(max = 43) val linkToken: String,
        @field:Size(max = 43) val proofToken: String,
        @field:Size(max = 32) val phoneNumber: String,
        @field:NotBlank @field:Size(max = 100) val name: String,
        @field:NotBlank @field:Size(max = 120) val school: String,
        @field:NotBlank @field:Size(max = 120) val crew: String,
        @field:Size(max = 500) val answer: String? = null,
        val privacyVersion: Int = 0
    ) {
        fun command() = ApplicationCommand(linkToken, proofToken, phoneNumber, name, school, crew, answer, privacyVersion)
    }

    data class AccessRequest(
        @field:Size(max = 11) val receiptCode: String,
        @field:Size(max = 43) val proofToken: String,
        @field:Size(max = 43) val linkToken: String? = null
    )

    data class UpdateRequest(val status: ParticipantStatus)
}
