package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.event.application.NonMemberEventService
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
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
class NonMemberEventController(
    private val service: NonMemberEventService,
    private val listing: com.boardbuddy.boardbuddyserver.event.application.EventListingService
) {
    @GetMapping("/api/public/events")
    fun list(@org.springframework.web.bind.annotation.RequestParam(defaultValue = "0") page: Int,
             @org.springframework.web.bind.annotation.RequestParam(defaultValue = "12") size: Int) =
        privateResponse("Public events", listing.publicList(page, size))

    @GetMapping("/api/public/events/{eventCode}")
    fun preview(@PathVariable eventCode: String): ResponseEntity<ApiResponse<NonMemberEventService.PublicEventPreview>> =
        privateResponse("Public event preview", service.previewPublicEvent(eventCode))

    data class AdmissionRequest(@field:NotBlank @field:Size(max = 100) val proofToken: String,
        val action: ApplicationAdmissionService.Action = ApplicationAdmissionService.Action.JOIN)

    @PostMapping("/api/public/events/{eventCode}/non-member/admission")
    fun admission(@PathVariable eventCode: String, @Valid @RequestBody request: AdmissionRequest) =
        privateResponse("Application queue", service.admissionStatus(eventCode, request.proofToken, request.action))

    @PostMapping("/api/public/events/{eventCode}/non-member/phone")
    fun startApplyPhone(
        @PathVariable eventCode: String,
        @Valid @RequestBody request: StartPhoneRequest
    ): ResponseEntity<ApiResponse<PhoneVerificationService.ChallengeStarted>> =
        privateResponse("Verification code sent", service.startApplyPhoneVerification(eventCode, request.phoneNumber))

    @PostMapping("/api/public/events/{eventCode}/non-member/phone/confirm")
    fun confirmApplyPhone(
        @PathVariable eventCode: String,
        @Valid @RequestBody request: ConfirmPhoneRequest
    ): ResponseEntity<ApiResponse<NonMemberEventService.PhoneVerifiedResult>> =
        privateResponse("Phone verified", service.confirmApplyPhoneVerification(eventCode, request.challengeId, request.code))

    @PostMapping("/api/public/events/{eventCode}/non-member/apply")
    fun apply(
        @PathVariable eventCode: String,
        @Valid @RequestBody request: ApplyRequest,
        @org.springframework.web.bind.annotation.RequestHeader(ApplicationAdmissionService.TICKET_HEADER, required = false) admissionTicket: String?
    ): ResponseEntity<ApiResponse<NonMemberEventService.NonMemberReceiptView>> =
        privateResponse(
            "Non-member application submitted",
            service.apply(
                eventCode,
                NonMemberEventService.ApplyCommand(
                    proofToken = request.proofToken,
                    phoneNumber = request.phoneNumber,
                    name = request.name,
                    schoolId = request.schoolId,
                    schoolName = request.schoolName,
                    crewName = request.crewName,
                    privacyAccepted = request.privacyAccepted == true,
                    privacyVersion = request.privacyVersion ?: 1,
                    thirdPartyAccepted = request.thirdPartyAccepted == true,
                    consentRevision = request.consentRevision,
                    admissionTicket = admissionTicket,
                    consentResponses = (request.consentResponses ?: emptyList()).map {
                        NonMemberEventService.ConsentResponseInput(it.consentItemId, it.agreed, it.responseText, it.documentVersion, it.contentHash)
                    }
                )
            )
        )

    @PostMapping("/api/public/non-member-applications/lookup/phone")
    fun startLookupPhone(
        @Valid @RequestBody request: StartLookupRequest
    ): ResponseEntity<ApiResponse<PhoneVerificationService.ChallengeStarted>> =
        privateResponse("Lookup verification code sent", service.startLookupPhoneVerification(request.receiptCode, request.phoneNumber))

    @PostMapping("/api/public/non-member-applications/lookup/confirm")
    fun confirmLookupPhone(
        @Valid @RequestBody request: ConfirmLookupRequest
    ): ResponseEntity<ApiResponse<NonMemberEventService.LookupVerifiedResult>> =
        privateResponse("Lookup verified", service.confirmLookupPhoneVerification(request.receiptCode, request.challengeId, request.code))

    @PostMapping("/api/public/non-member-applications/cancel")
    fun cancel(
        @Valid @RequestBody request: CancelRequest
    ): ResponseEntity<ApiResponse<NonMemberEventService.NonMemberReceiptView>> =
        privateResponse("Application cancelled", service.cancelApplication(request.receiptCode, request.proofToken))

    @GetMapping("/api/dashboard/events/{eventId}/roster")
    fun unifiedRoster(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<List<NonMemberEventService.UnifiedRosterItem>>> =
        privateResponse("Unified event roster", service.unifiedRoster(accountId, eventId))

    @PatchMapping("/api/dashboard/events/{eventId}/non-members/{receiptCode}/status")
    fun updateNonMemberStatus(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @PathVariable receiptCode: String,
        @RequestBody request: UpdateStatusRequest
    ): ResponseEntity<ApiResponse<NonMemberEventService.UnifiedRosterItem>> =
        privateResponse("Non-member status updated", service.updateNonMemberStatus(accountId, eventId, receiptCode, request.status))

    @PatchMapping("/api/dashboard/events/{eventId}/non-members/{receiptCode}/management")
    fun updateNonMemberManagement(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @PathVariable receiptCode: String,
        @Valid @RequestBody request: UpdateManagementRequest
    ): ResponseEntity<ApiResponse<NonMemberEventService.UnifiedRosterItem>> =
        privateResponse(
            "Non-member management updated",
            service.updateNonMemberManagement(accountId, eventId, receiptCode, request.paymentStatus, request.managerMemo)
        )

    private fun <T> privateResponse(message: String, data: T): ResponseEntity<ApiResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(200, message, data))

    data class StartPhoneRequest(@field:NotBlank @field:Size(max = 32) val phoneNumber: String)

    data class ConfirmPhoneRequest(
        @field:NotBlank @field:Size(max = 36) val challengeId: String,
        @field:Pattern(regexp = "[0-9]{6}") val code: String
    )

    data class ConsentResponseItem(
        val consentItemId: Long,
        val agreed: Boolean? = null,
        @field:Size(max = 5000) val responseText: String? = null,
        val documentVersion: Int? = null,
        @field:Size(max = 128) val contentHash: String? = null
    )

    data class ApplyRequest(
        @field:NotBlank @field:Size(max = 64) val proofToken: String,
        @field:NotBlank @field:Size(max = 32) val phoneNumber: String,
        @field:NotBlank @field:Size(max = 100) val name: String,
        val schoolId: Long? = null,
        @field:NotBlank @field:Size(max = 120) val schoolName: String,
        @field:NotBlank @field:Size(max = 120) val crewName: String,
        val privacyAccepted: Boolean? = false,
        val privacyVersion: Int? = 1,
        val thirdPartyAccepted: Boolean? = false,
        @field:Size(max = 64) val consentRevision: String? = null,
        val consentResponses: List<@Valid ConsentResponseItem>? = emptyList()
    )

    data class StartLookupRequest(
        @field:NotBlank @field:Size(max = 11) val receiptCode: String,
        @field:NotBlank @field:Size(max = 32) val phoneNumber: String
    )

    data class ConfirmLookupRequest(
        @field:NotBlank @field:Size(max = 11) val receiptCode: String,
        @field:NotBlank @field:Size(max = 36) val challengeId: String,
        @field:Pattern(regexp = "[0-9]{6}") val code: String
    )

    data class CancelRequest(
        @field:NotBlank @field:Size(max = 11) val receiptCode: String,
        @field:NotBlank @field:Size(max = 64) val proofToken: String
    )

    data class UpdateStatusRequest(val status: ParticipantStatus)

    data class UpdateManagementRequest(
        val paymentStatus: PaymentStatus? = null,
        @field:Size(max = 1000) val managerMemo: String? = null
    )
}
