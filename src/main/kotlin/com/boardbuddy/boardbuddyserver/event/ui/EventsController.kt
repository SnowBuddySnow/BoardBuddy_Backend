package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.fasterxml.jackson.annotation.JsonInclude
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountProfileRepository
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.event.application.EventConsentService
import com.boardbuddy.boardbuddyserver.event.application.EventPaymentService
import com.boardbuddy.boardbuddyserver.event.application.EventService
import com.boardbuddy.boardbuddyserver.event.application.EventListingService
import com.boardbuddy.boardbuddyserver.event.application.EventConfigurationService
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.PageRequest
import org.springframework.web.bind.annotation.RequestParam
import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory
import com.boardbuddy.boardbuddyserver.event.domain.ConsentResponseType
import com.boardbuddy.boardbuddyserver.event.domain.Event
import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsent
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsentDraft
import com.boardbuddy.boardbuddyserver.event.domain.EventPlanningMode
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Digits
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.time.LocalDateTime

@RestController
@RequestMapping
class EventsController(
    private val eventService: EventService,
    private val eventConsentService: EventConsentService,
    private val eventPaymentService: EventPaymentService,
    private val accountProfileRepository: AccountProfileRepository,
    private val eventListingService: EventListingService,
    private val eventConfigurationService: EventConfigurationService,
    private val collaboration: com.boardbuddy.boardbuddyserver.event.application.EventCrewCollaborationService? = null
) {

    private fun participantResponse(participant: EventParticipant): ParticipantResponse {
        val name = accountProfileRepository.findById(participant.account.id!!).orElse(null)?.displayName
        return ParticipantResponse.from(participant, name)
    }

    data class AdmissionRequest(val action: ApplicationAdmissionService.Action = ApplicationAdmissionService.Action.JOIN)

    @PostMapping("/api/events/{eventId}/admission")
    fun admission(@CurrentAccount accountId: Long, @PathVariable eventId: Long, @RequestBody request: AdmissionRequest) =
        ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(
            ApiResponse.success(200, "Application queue", eventService.admissionStatus(accountId, eventId, request.action)))

    // --- User-facing APIs ---

    private fun listResponse(entry: EventListingService.Entry) = EventResponse.from(entry.event,
        entry.joinedCount, entry.event.legacyOrganizerGroup?.name, entry.currentUserStatus, entry.groupizeAdmissionAllowed,
        entry.coHostCrew?.id, entry.coHostCrew?.name)

    private fun singleEventResponse(
        event: Event,
        joinedCount: Long,
        currentUserStatus: ParticipantStatus?,
        groupizeAdmissionAllowed: Boolean?
    ): EventResponse {
        val coHost = collaboration?.acceptedCrew(event)
        return EventResponse.from(
            event,
            joinedCount,
            event.legacyOrganizerGroup?.name,
            currentUserStatus,
            groupizeAdmissionAllowed,
            coHost?.id,
            coHost?.name
        )
    }

    data class EventPage(val items: List<EventResponse>, val page: Int, val size: Int, val hasNext: Boolean)

    @GetMapping("/api/events/page", "/api/dashboard/events/page")
    fun eventPage(@CurrentAccount accountId: Long, request: HttpServletRequest,
                  @RequestParam(defaultValue = "0") page: Int,
                  @RequestParam(defaultValue = "30") size: Int): ResponseEntity<ApiResponse<EventPage>> {
        require(page >= 0 && size in 1..100) { "Page must be non-negative and size must be between 1 and 100" }
        val listing = eventListingService.list(accountId, request.requestURI.startsWith("/api/dashboard/"), PageRequest.of(page, size))
        return ResponseEntity.ok(ApiResponse.success(200, "Events retrieved successfully",
            EventPage(listing.items.map(::listResponse), page, size, listing.hasNext)))
    }

    @GetMapping("/api/events")
    fun listParties(
        @CurrentAccount accountId: Long
    ): ResponseEntity<ApiResponse<List<EventResponse>>> {
        // Compatibility endpoint keeps the complete array contract; new clients can use /page.
        val response = eventListingService.list(accountId, false, Pageable.unpaged()).items.map(::listResponse)
        return ResponseEntity.ok(ApiResponse.success(200, "Parties retrieved successfully", response))
    }

    @GetMapping("/api/events/{eventId}")
    fun getEvent(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<EventResponse>> {
        val (event, canInviteGuests) = eventService.getEventDetail(accountId, eventId)
        val response = singleEventResponse(
            event,
            eventService.getJoinedCount(event.id!!),
            eventService.getCurrentUserStatus(event.id!!, accountId),
            groupizeAdmissionAllowed = eventService.getGroupizeAdmissionAllowed(event, accountId)
        ).copy(canInviteGuests = canInviteGuests)
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
            .body(ApiResponse.success(200, "Event retrieved successfully", response))
    }

    @PostMapping("/api/events/{eventId}/join")
    fun joinEvent(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @org.springframework.web.bind.annotation.RequestHeader(ApplicationAdmissionService.TICKET_HEADER, required = false) admissionTicket: String?
    ): ResponseEntity<ApiResponse<ParticipantResponse>> {
        val participant = eventService.joinEvent(accountId, eventId, admissionTicket)
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(ApiResponse.success(201, "Joined event successfully", participantResponse(participant)))
    }

    @PostMapping("/api/events/{eventId}/cancel")
    fun cancelEvent(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<ParticipantResponse>> {
        val participant = eventService.cancelParticipation(accountId, eventId)
        return ResponseEntity.ok(ApiResponse.success(200, "Participation cancelled successfully", participantResponse(participant)))
    }

    @GetMapping("/api/events/{eventId}/consents")
    fun getParticipantConsents(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<ParticipantConsentResponse>> {
        val response = ParticipantConsentResponse.from(
            eventConsentService.getParticipantState(accountId, eventId)
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Event consents retrieved successfully", response))
    }

    @PostMapping("/api/events/{eventId}/consents/responses")
    fun submitParticipantConsents(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @Valid @RequestBody request: SubmitConsentResponsesRequest,
        servletRequest: HttpServletRequest
    ): ResponseEntity<ApiResponse<ParticipantConsentResponse>> {
        val response = ParticipantConsentResponse.from(
            eventConsentService.submitResponses(
                accountId,
                eventId,
                request.responses.map { it.toCommand() },
                servletRequest.remoteAddr,
                servletRequest.getHeader("User-Agent")
            )
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Event consents submitted successfully", response))
    }

    @PutMapping("/api/events/{eventId}/consents/draft")
    fun saveParticipantConsentDraft(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @Valid @RequestBody request: SubmitConsentResponsesRequest
    ): ResponseEntity<ApiResponse<ParticipantConsentResponse>> {
        val response = ParticipantConsentResponse.from(
            eventConsentService.saveDraft(
                accountId,
                eventId,
                request.responses.map { it.toCommand() }
            )
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Event consent draft saved successfully", response))
    }

    @GetMapping("/api/events/{eventId}/payment-info")
    fun getParticipantPaymentInfo(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<PaymentPolicyResponse>> {
        val event = eventPaymentService.getParticipantPaymentInfo(accountId, eventId)
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Event payment information retrieved successfully",
                PaymentPolicyResponse.from(event)
            )
        )
    }

    @GetMapping("/api/events/{eventId}/refund-policy")
    fun getParticipantRefundPolicy(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<RefundPolicyResponse>> {
        val event = eventService.getEvent(accountId, eventId)
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Event cancellation policy retrieved successfully",
                RefundPolicyResponse.from(event)
            )
        )
    }

    @GetMapping("/api/events/{eventId}/chat-access")
    fun getChatAccess(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<ChatAccessResponse>> {
        val event = eventService.getChatAccess(accountId, eventId)
        return ResponseEntity.ok(ApiResponse.success(200, "Event chat access retrieved successfully", ChatAccessResponse.from(event)))
    }

    // --- Dashboard / Organizer APIs ---

    data class CreateConfigurationRequest(
        @field:Valid val event: CreateEventRequest,
        @field:Valid val consents: ConfigureConsentsRequest,
        @field:Size(max = 20000) val refundPolicy: String?
    )

    data class UpdateConfigurationRequest(
        @field:Valid val event: UpdateEventRequest,
        @field:Valid val consents: ConfigureConsentsRequest,
        @field:Size(max = 20000) val refundPolicy: String?
    )

    @PostMapping("/api/dashboard/events/configurations")
    fun createConfiguration(@CurrentAccount accountId: Long,
                            @Valid @RequestBody request: CreateConfigurationRequest): ResponseEntity<ApiResponse<EventResponse>> {
        val event = eventConfigurationService.create(accountId, request.event.toCommand(),
            request.consents.consentWindowMinutes, request.consents.items.map { it.toCommand() }, request.refundPolicy)
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(201, "Event configuration saved",
            singleEventResponse(event, 0, null, null)))
    }

    @PutMapping("/api/dashboard/events/{eventId}/configuration")
    fun updateConfiguration(@CurrentAccount accountId: Long, @PathVariable eventId: Long,
                            @Valid @RequestBody request: UpdateConfigurationRequest): ResponseEntity<ApiResponse<EventResponse>> {
        val event = eventConfigurationService.update(accountId, eventId, request.event.toCommand(),
            request.consents.consentWindowMinutes, request.consents.items.map { it.toCommand() }, request.refundPolicy)
        return ResponseEntity.ok(ApiResponse.success(200, "Event configuration saved",
            singleEventResponse(event, eventService.getJoinedCount(eventId),
                eventService.getCurrentUserStatus(eventId, accountId), eventService.getGroupizeAdmissionAllowed(event, accountId))))
    }

    @GetMapping("/api/dashboard/events")
    fun listDashboardParties(
        @CurrentAccount accountId: Long
    ): ResponseEntity<ApiResponse<List<EventResponse>>> {
        val response = eventListingService.list(accountId, true, Pageable.unpaged()).items.map(::listResponse)
        return ResponseEntity.ok(ApiResponse.success(200, "Dashboard parties retrieved successfully", response))
    }

    @PostMapping("/api/dashboard/events")
    fun createEvent(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: CreateEventRequest
    ): ResponseEntity<ApiResponse<EventResponse>> {
        val event = eventService.createEvent(accountId, request.toCommand())
        val response = singleEventResponse(
            event,
            eventService.getJoinedCount(event.id!!),
            eventService.getCurrentUserStatus(event.id!!, accountId),
            groupizeAdmissionAllowed = eventService.getGroupizeAdmissionAllowed(event, accountId)
        )
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(ApiResponse.success(201, "Event created successfully", response))
    }

    @GetMapping("/api/dashboard/events/{eventId}")
    fun getEventDashboard(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<EventResponse>> {
        val event = eventService.getEventDashboard(accountId, eventId)
        val response = singleEventResponse(
            event,
            eventService.getJoinedCount(event.id!!),
            eventService.getCurrentUserStatus(event.id!!, accountId),
            groupizeAdmissionAllowed = eventService.getGroupizeAdmissionAllowed(event, accountId)
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Dashboard event retrieved successfully", response))
    }

    @GetMapping("/api/dashboard/events/{eventId}/consents")
    fun getEventConsentConfiguration(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<ConsentConfigurationResponse>> {
        val response = ConsentConfigurationResponse.from(
            eventConsentService.getConfiguration(accountId, eventId, true)
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Event consent configuration retrieved successfully", response))
    }

    @GetMapping("/api/dashboard/events/{eventId}/payment-policy")
    fun getEventPaymentPolicy(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<PaymentPolicyResponse>> {
        val event = eventPaymentService.getDashboardPaymentInfo(accountId, eventId)
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Event payment policy retrieved successfully",
                PaymentPolicyResponse.from(event)
            )
        )
    }

    @PutMapping("/api/dashboard/events/{eventId}/payment-policy")
    fun configureEventPaymentPolicy(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @Valid @RequestBody request: PaymentPolicyRequest
    ): ResponseEntity<ApiResponse<PaymentPolicyResponse>> {
        val event = eventPaymentService.configure(accountId, eventId, request.toCommand())
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Event payment policy configured successfully",
                PaymentPolicyResponse.from(event)
            )
        )
    }

    @GetMapping("/api/dashboard/events/{eventId}/refund-policy")
    fun getEventRefundPolicy(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<RefundPolicyResponse>> {
        val event = eventPaymentService.getDashboardPaymentInfo(accountId, eventId)
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Event cancellation policy retrieved successfully",
                RefundPolicyResponse.from(event)
            )
        )
    }

    @PutMapping("/api/dashboard/events/{eventId}/refund-policy")
    fun configureEventRefundPolicy(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @Valid @RequestBody request: RefundPolicyRequest
    ): ResponseEntity<ApiResponse<RefundPolicyResponse>> {
        val event = eventPaymentService.configureRefundPolicy(accountId, eventId, request.refundPolicy)
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Event cancellation policy configured successfully",
                RefundPolicyResponse.from(event)
            )
        )
    }

    @PutMapping("/api/dashboard/events/{eventId}/consents")
    fun configureEventConsents(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @Valid @RequestBody request: ConfigureConsentsRequest
    ): ResponseEntity<ApiResponse<ConsentConfigurationResponse>> {
        val response = ConsentConfigurationResponse.from(
            eventConsentService.configure(
                accountId,
                eventId,
                request.consentWindowMinutes,
                request.items.map { it.toCommand() }
            )
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Event consents configured successfully", response))
    }

    @PatchMapping("/api/dashboard/events/{eventId}")
    fun updateEvent(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @Valid @RequestBody request: UpdateEventRequest
    ): ResponseEntity<ApiResponse<EventResponse>> {
        val event = eventService.updateEvent(accountId, eventId, request.toCommand())
        val response = singleEventResponse(
            event,
            eventService.getJoinedCount(event.id!!),
            eventService.getCurrentUserStatus(event.id!!, accountId),
            groupizeAdmissionAllowed = eventService.getGroupizeAdmissionAllowed(event, accountId)
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Event updated successfully", response))
    }

    @DeleteMapping("/api/dashboard/events/{eventId}")
    fun deleteEvent(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<Void>> {
        eventService.deleteEvent(accountId, eventId)
        return ResponseEntity.ok(ApiResponse.success(200, "Event deleted successfully"))
    }

    @GetMapping("/api/dashboard/events/{eventId}/participants")
    fun listParticipants(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<List<ParticipantResponse>>> {
        val participants = eventService.listParticipants(accountId, eventId)
        val names = if (participants.isEmpty()) emptyMap() else accountProfileRepository
            .findByAccountIdIn(participants.map { it.account.id!! }.distinct())
            .associate { it.accountId!! to it.displayName }
        val response = participants.map { ParticipantResponse.from(it, names[it.account.id]) }
        return ResponseEntity.ok(ApiResponse.success(200, "Participants retrieved successfully", response))
    }

    @GetMapping("/api/dashboard/events/{eventId}/consent-responses")
    fun getManagerConsentResponses(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long
    ): ResponseEntity<ApiResponse<EventConsentService.ManagerResponseSheet>> {
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Event consent responses retrieved successfully",
                eventConsentService.getManagerResponseSheet(accountId, eventId)
            )
        )
    }

    @PostMapping("/api/dashboard/events/{eventId}/consent-responses/reveal")
    fun revealManagerConsentResponses(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @Valid @RequestBody request: PrivacyAccessRequest
    ): ResponseEntity<ApiResponse<EventConsentService.ManagerResponseSheet>> {
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Private consent responses revealed successfully",
                eventConsentService.revealManagerResponseSheet(accountId, eventId, request.reason)
            )
        )
    }

    @PostMapping("/api/dashboard/events/{eventId}/consent-responses/export")
    fun exportManagerConsentResponses(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @Valid @RequestBody request: ConsentExportRequest
    ): ResponseEntity<ByteArray> {
        val export = eventConsentService.exportManagerResponseSheet(
            accountId,
            eventId,
            request.reason,
            request.includeSensitive,
            request.itemIds
        )
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"${export.filename}\"")
            .contentType(
                MediaType.parseMediaType(
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                )
            )
            .contentLength(export.content.size.toLong())
            .body(export.content)
    }

    @PatchMapping("/api/dashboard/events/{eventId}/participants/{userId}")
    fun updateParticipantStatus(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @PathVariable userId: Long,
        @Valid @RequestBody request: UpdateParticipantStatusRequest
    ): ResponseEntity<ApiResponse<ParticipantResponse>> {
        val participant = eventService.updateParticipantStatus(accountId, eventId, userId, request.status)
        return ResponseEntity.ok(ApiResponse.success(200, "Participant status updated successfully", participantResponse(participant)))
    }

    @PatchMapping("/api/dashboard/events/{eventId}/participants/{userId}/management")
    fun updateParticipantManagementDetails(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @PathVariable userId: Long,
        @Valid @RequestBody request: UpdateParticipantManagementRequest
    ): ResponseEntity<ApiResponse<ParticipantResponse>> {
        val participant = eventService.updateParticipantManagementDetails(
            accountId, eventId, userId, request.paymentStatus, request.managerMemo
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Participant management details updated successfully", participantResponse(participant)))
    }

    @PatchMapping("/api/dashboard/events/{eventId}/chat-access")
    fun updateChatAccess(
        @CurrentAccount accountId: Long,
        @PathVariable eventId: Long,
        @Valid @RequestBody request: UpdateChatAccessRequest
    ): ResponseEntity<ApiResponse<ChatAccessResponse>> {
        val event = eventService.updateChatAccess(
            accountId, eventId, request.chatUrl, request.chatPasscode, request.chatInstructions
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Event chat access updated successfully", ChatAccessResponse.from(event)))
    }

    // --- Request DTOs ---

    data class CreateEventRequest(
        @field:NotBlank
        @field:Size(max = 100)
        val title: String,
        val description: String?,
        @field:Size(max = 50)
        val activityType: String?,
        val planningMode: EventPlanningMode?,
        val applicationStartsAt: LocalDateTime?,
        @field:NotNull
        val startsAt: LocalDateTime,
        val endsAt: LocalDateTime?,
        @field:Size(max = 200)
        val locationName: String?,
        @field:Size(max = 500)
        val locationAddress: String?,
        @field:NotNull
        @field:Min(1)
        val capacity: Int,
        @field:Min(1)
        val crewMemberLimit: Int?,
        val kusbfAssociated: Boolean?,
        @field:NotNull
        val visibilityType: VisibilityType,
        @field:NotNull
        val joinPolicy: JoinPolicy,
        val organizerGroupId: Long?,
        val capacityLimited: Boolean? = null,
        val showOnSeasonCalendar: Boolean? = null,
        val hostCrewId: Long? = null,
        val allowNonMemberApplications: Boolean? = null,
        val invitedCrewId: Long? = null
    ) {
        fun toCommand(): EventService.CreateEventCommand {
            return EventService.CreateEventCommand(
                title, description, activityType, planningMode, applicationStartsAt, startsAt, endsAt,
                locationName, locationAddress, capacity, crewMemberLimit, kusbfAssociated, visibilityType, joinPolicy,
                organizerGroupId, capacityLimited, showOnSeasonCalendar, hostCrewId, allowNonMemberApplications, invitedCrewId
            )
        }
    }

    data class UpdateEventRequest(
        @field:Size(max = 100)
        val title: String?,
        val description: String?,
        @field:Size(max = 50)
        val activityType: String?,
        val planningMode: EventPlanningMode?,
        val applicationStartsAt: LocalDateTime?,
        val startsAt: LocalDateTime?,
        val endsAt: LocalDateTime?,
        @field:Size(max = 200)
        val locationName: String?,
        @field:Size(max = 500)
        val locationAddress: String?,
        @field:Min(1)
        val capacity: Int?,
        @field:Min(1)
        val crewMemberLimit: Int?,
        val kusbfAssociated: Boolean?,
        val visibilityType: VisibilityType?,
        val joinPolicy: JoinPolicy?,
        val organizerGroupId: Long?,
        val status: EventStatus?,
        val capacityLimited: Boolean? = null,
        val showOnSeasonCalendar: Boolean? = null,
        val allowNonMemberApplications: Boolean? = null
    ) {
        fun toCommand(): EventService.UpdateEventCommand {
            return EventService.UpdateEventCommand(
                title, description, activityType, planningMode, applicationStartsAt, startsAt, endsAt,
                locationName, locationAddress, capacity, crewMemberLimit, kusbfAssociated, visibilityType, joinPolicy,
                organizerGroupId, status, capacityLimited, showOnSeasonCalendar, allowNonMemberApplications
            )
        }
    }

    data class UpdateParticipantStatusRequest(
        @field:NotNull
        val status: ParticipantStatus
    )

    data class UpdateParticipantManagementRequest(
        val paymentStatus: PaymentStatus?,
        @field:Size(max = 1000)
        val managerMemo: String?
    )

    data class UpdateChatAccessRequest(
        @field:Size(max = 1000)
        val chatUrl: String?,
        @field:Size(max = 100)
        val chatPasscode: String?,
        @field:Size(max = 1000)
        val chatInstructions: String?
    )

    data class ConfigureConsentsRequest(
        @field:Min(1)
        @field:Max(1440)
        val consentWindowMinutes: Int?,
        @field:NotNull
        @field:Size(max = 30)
        val items: List<@Valid ConsentItemRequest>
    )

    data class ConsentItemRequest(
        @field:NotNull
        val category: ConsentCategory,
        @field:NotBlank
        @field:Size(max = 200)
        val title: String,
        @field:NotBlank
        @field:Size(max = 20000)
        val content: String,
        val responseType: ConsentResponseType?,
        val required: Boolean = false,
        @field:Min(0)
        val displayOrder: Int = 0
    ) {
        fun toCommand(): EventConsentService.ConsentItemCommand {
            return EventConsentService.ConsentItemCommand(
                category,
                title,
                content,
                responseType ?: ConsentResponseType.CHECKBOX,
                required,
                displayOrder
            )
        }
    }

    data class SubmitConsentResponsesRequest(
        @field:NotNull
        @field:Size(max = 30)
        val responses: List<@Valid ConsentResponseRequest>
    )

    data class PrivacyAccessRequest(
        @field:NotBlank
        @field:Size(min = 5, max = 300)
        val reason: String
    )

    data class ConsentExportRequest(
        @field:NotBlank
        @field:Size(min = 5, max = 300)
        val reason: String,
        val includeSensitive: Boolean = false,
        @field:Size(max = 30)
        val itemIds: List<@NotNull Long>? = null
    )

    data class PaymentPolicyRequest(
        val paymentRequired: Boolean,
        @field:DecimalMin(value = "0.01")
        @field:Digits(integer = 10, fraction = 2)
        val participationFee: BigDecimal?,
        @field:Size(min = 3, max = 3)
        val paymentCurrency: String?,
        @field:Size(max = 100)
        val bankName: String?,
        @field:Size(max = 100)
        val bankAccountNumber: String?,
        @field:Size(max = 100)
        val bankAccountHolder: String?,
        val paymentDeadlineAt: LocalDateTime?,
        @field:Size(max = 20000)
        val paymentInstructions: String?,
        @field:Size(max = 20000)
        val refundPolicy: String?
    ) {
        fun toCommand(): EventPaymentService.PaymentPolicyCommand {
            return EventPaymentService.PaymentPolicyCommand(
                paymentRequired = paymentRequired,
                participationFee = participationFee,
                paymentCurrency = paymentCurrency,
                bankName = bankName,
                bankAccountNumber = bankAccountNumber,
                bankAccountHolder = bankAccountHolder,
                paymentDeadlineAt = paymentDeadlineAt,
                paymentInstructions = paymentInstructions,
                refundPolicy = refundPolicy
            )
        }
    }

    data class RefundPolicyRequest(
        @field:Size(max = 20000)
        val refundPolicy: String?
    )

    data class ConsentResponseRequest(
        @field:NotNull
        val consentItemId: Long?,
        @field:Min(1)
        val documentVersion: Int,
        @field:NotBlank
        @field:Size(min = 64, max = 64)
        val contentHash: String,
        val agreed: Boolean?,
        @field:Size(max = 5000)
        val responseText: String?
    ) {
        fun toCommand(): EventConsentService.ConsentResponseCommand {
            return EventConsentService.ConsentResponseCommand(
                consentItemId,
                documentVersion,
                contentHash,
                agreed,
                responseText
            )
        }
    }

    // --- Response DTOs ---

    data class EventResponse(
        val id: Long,
        val eventCode: String?,
        val title: String,
        val description: String?,
        val activityType: String?,
        val planningMode: EventPlanningMode,
        val applicationStartsAt: LocalDateTime?,
        val startsAt: LocalDateTime,
        val endsAt: LocalDateTime?,
        val locationName: String?,
        val locationAddress: String?,
        val capacity: Int,
        val crewMemberLimit: Int?,
        val consentWindowMinutes: Int?,
        val paymentRequired: Boolean,
        val participationFee: BigDecimal?,
        val paymentCurrency: String?,
        val paymentDeadlineAt: LocalDateTime?,
        val kusbfAssociated: Boolean,
        val status: EventStatus,
        val visibilityType: VisibilityType,
        val joinPolicy: JoinPolicy,
        val createdByUserId: Long,
        val organizerGroupId: Long?,
        val organizerGroupName: String?,
        val joinedCount: Long,
        val currentUserStatus: ParticipantStatus?,
        val capacityLimited: Boolean = true,
        val groupizeEnabled: Boolean = false,
        val parentEventId: Long? = null,
        val parentEventTitle: String? = null,
        val groupizeAdmissionAllowed: Boolean? = null,
        val showOnSeasonCalendar: Boolean = false,
        val hostCrewId: Long? = null,
        val hostCrewName: String? = null,
        val coHostCrewId: Long? = null,
        val coHostCrewName: String? = null,
        val allowNonMemberApplications: Boolean = false,
        // Only the member detail endpoint computes this permission for the current account.
        @get:JsonInclude(JsonInclude.Include.NON_NULL)
        val canInviteGuests: Boolean? = null
    ) {
        companion object {
            fun from(
                event: Event,
                joinedCount: Long,
                organizerGroupName: String?,
                currentUserStatus: ParticipantStatus?,
                groupizeAdmissionAllowed: Boolean?,
                coHostCrewId: Long? = null,
                coHostCrewName: String? = null
            ): EventResponse {
                return EventResponse(
                    id = event.id!!,
                    eventCode = event.publicCode,
                    title = event.title,
                    description = event.description,
                    activityType = event.activityType,
                    planningMode = event.planningMode,
                    applicationStartsAt = event.applicationStartsAt,
                    startsAt = event.startsAt,
                    endsAt = event.endsAt,
                    locationName = event.locationName,
                    locationAddress = event.locationAddress,
                    capacity = event.capacity,
                    crewMemberLimit = event.crewMemberLimit,
                    consentWindowMinutes = event.consentWindowMinutes,
                    paymentRequired = event.isPaymentRequired(),
                    participationFee = event.participationFee,
                    paymentCurrency = event.paymentCurrency,
                    paymentDeadlineAt = event.paymentDeadlineAt,
                    kusbfAssociated = event.isKusbfAssociated(),
                    status = event.status,
                    visibilityType = event.visibilityType,
                    joinPolicy = event.joinPolicy,
                    createdByUserId = event.createdByUserId,
                    organizerGroupId = event.legacyOrganizerGroup?.id,
                    hostCrewId = event.resolvedHostCrew?.id,
                    hostCrewName = event.resolvedHostCrew?.name,
                    coHostCrewId = coHostCrewId,
                    coHostCrewName = coHostCrewName,
                    allowNonMemberApplications = event.allowNonMemberApplications,
                    organizerGroupName = organizerGroupName,
                    joinedCount = joinedCount,
                    currentUserStatus = currentUserStatus,
                    capacityLimited = event.capacityLimited,
                    groupizeEnabled = event.groupizeEnabled,
                    parentEventId = event.parentEvent?.id,
                    parentEventTitle = event.parentEvent?.title,
                    groupizeAdmissionAllowed = groupizeAdmissionAllowed,
                    showOnSeasonCalendar = event.showOnSeasonCalendar
                )
            }
        }
    }

    data class ParticipantResponse(
        val id: Long,
        val participantCode: String?,
        val eventId: Long,
        val userId: Long,
        val userName: String?,
        val status: ParticipantStatus,
        val paymentStatus: PaymentStatus?,
        val managerMemo: String?,
        val joinedAt: LocalDateTime?,
        val cancelledAt: LocalDateTime?,
        val consentDueAt: LocalDateTime?,
        val consentCompletedAt: LocalDateTime?,
        val cancellationReason: String?,
        val declaredSchoolName: String? = null,
        val declaredCrewName: String? = null,
        val convertedFromNonMember: Boolean = false
    ) {
        companion object {
            fun from(participant: EventParticipant, userName: String?): ParticipantResponse {
                return ParticipantResponse(
                    id = participant.id!!,
                    participantCode = participant.publicCode,
                    eventId = participant.event.id!!,
                    userId = participant.account.id!!,
                    userName = userName,
                    status = participant.status,
                    paymentStatus = participant.paymentStatus,
                    managerMemo = participant.managerMemo,
                    joinedAt = participant.joinedAt,
                    cancelledAt = participant.cancelledAt,
                    consentDueAt = participant.consentDueAt,
                    consentCompletedAt = participant.consentCompletedAt,
                    cancellationReason = participant.cancellationReason,
                    declaredSchoolName = participant.declaredSchoolName,
                    declaredCrewName = participant.declaredCrewName,
                    convertedFromNonMember = participant.convertedFromNonMemberId != null
                )
            }
        }
    }

    data class ConsentConfigurationResponse(
        val consentWindowMinutes: Int?,
        val items: List<ConsentItemResponse>,
        val configurationLocked: Boolean
    ) {
        companion object {
            fun from(configuration: EventConsentService.ConsentConfiguration): ConsentConfigurationResponse {
                return ConsentConfigurationResponse(
                    configuration.consentWindowMinutes,
                    configuration.items.map { ConsentItemResponse.from(it) },
                    configuration.configurationLocked
                )
            }
        }
    }

    data class ConsentItemResponse(
        val id: Long,
        val consentItemCode: String?,
        val category: ConsentCategory,
        val title: String,
        val content: String,
        val contentHash: String,
        val responseType: ConsentResponseType,
        val required: Boolean,
        val displayOrder: Int,
        val documentVersion: Int
    ) {
        companion object {
            fun from(item: EventConsentItem): ConsentItemResponse {
                return ConsentItemResponse(
                    id = item.id!!,
                    consentItemCode = item.publicCode,
                    category = item.category,
                    title = item.title,
                    content = item.content,
                    contentHash = item.contentHash,
                    responseType = item.responseType,
                    required = item.required,
                    displayOrder = item.displayOrder,
                    documentVersion = item.documentVersion
                )
            }
        }
    }

    data class ConsentAnswerResponse(
        val consentItemId: Long,
        val agreed: Boolean?,
        val responseText: String?,
        val documentVersion: Int,
        val contentHash: String,
        val respondedAt: LocalDateTime?
    ) {
        companion object {
            fun from(response: EventParticipantConsent): ConsentAnswerResponse {
                return ConsentAnswerResponse(
                    consentItemId = response.consentItem.id!!,
                    agreed = response.agreed,
                    responseText = response.responseText,
                    documentVersion = response.documentVersion,
                    contentHash = response.contentHash,
                    respondedAt = response.respondedAt
                )
            }
        }
    }

    data class ConsentDraftResponse(
        val consentItemId: Long,
        val agreed: Boolean?,
        val responseText: String?,
        val documentVersion: Int,
        val contentHash: String,
        val updatedAt: LocalDateTime?
    ) {
        companion object {
            fun from(draft: EventParticipantConsentDraft): ConsentDraftResponse {
                return ConsentDraftResponse(
                    consentItemId = draft.consentItem.id!!,
                    agreed = draft.agreed,
                    responseText = draft.responseText,
                    documentVersion = draft.documentVersion,
                    contentHash = draft.contentHash,
                    updatedAt = draft.updatedAt
                )
            }
        }
    }

    data class PaymentPolicyResponse(
        val paymentRequired: Boolean,
        val participationFee: BigDecimal?,
        val paymentCurrency: String?,
        val bankName: String?,
        val bankAccountNumber: String?,
        val bankAccountHolder: String?,
        val paymentDeadlineAt: LocalDateTime?,
        val paymentInstructions: String?,
        val refundPolicy: String?
    ) {
        companion object {
            fun from(event: Event): PaymentPolicyResponse {
                return PaymentPolicyResponse(
                    paymentRequired = event.isPaymentRequired(),
                    participationFee = event.participationFee,
                    paymentCurrency = event.paymentCurrency,
                    bankName = event.bankName,
                    bankAccountNumber = event.bankAccountNumber,
                    bankAccountHolder = event.bankAccountHolder,
                    paymentDeadlineAt = event.paymentDeadlineAt,
                    paymentInstructions = event.paymentInstructions,
                    refundPolicy = event.refundPolicy
                )
            }
        }
    }

    data class RefundPolicyResponse(val refundPolicy: String?) {
        companion object {
            fun from(event: Event): RefundPolicyResponse {
                return RefundPolicyResponse(event.refundPolicy)
            }
        }
    }

    data class ParticipantConsentResponse(
        val participantStatus: ParticipantStatus,
        val consentDueAt: LocalDateTime?,
        val consentCompletedAt: LocalDateTime?,
        val items: List<ConsentItemResponse>,
        val responses: List<ConsentAnswerResponse>,
        val drafts: List<ConsentDraftResponse>
    ) {
        companion object {
            fun from(state: EventConsentService.ParticipantConsentState): ParticipantConsentResponse {
                return ParticipantConsentResponse(
                    participantStatus = state.participant.status,
                    consentDueAt = state.participant.consentDueAt,
                    consentCompletedAt = state.participant.consentCompletedAt,
                    items = state.items.map { ConsentItemResponse.from(it) },
                    responses = state.responses.map { ConsentAnswerResponse.from(it) },
                    drafts = state.drafts.map { ConsentDraftResponse.from(it) }
                )
            }
        }
    }

    data class ChatAccessResponse(
        val chatUrl: String?,
        val chatPasscode: String?,
        val chatInstructions: String?
    ) {
        companion object {
            fun from(event: Event): ChatAccessResponse {
                return ChatAccessResponse(event.chatUrl, event.chatPasscode, event.chatInstructions)
            }
        }
    }
}
