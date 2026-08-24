package com.boardbuddy.boardbuddyserver.event.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus;
import com.boardbuddy.boardbuddyserver.event.application.EventService;
import com.boardbuddy.boardbuddyserver.event.application.EventConsentService;
import com.boardbuddy.boardbuddyserver.event.application.EventPaymentService;
import com.boardbuddy.boardbuddyserver.event.domain.ConsentCategory;
import com.boardbuddy.boardbuddyserver.event.domain.ConsentResponseType;
import com.boardbuddy.boardbuddyserver.event.domain.EventConsentItem;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsent;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipantConsentDraft;
import com.boardbuddy.boardbuddyserver.event.domain.JoinPolicy;
import com.boardbuddy.boardbuddyserver.event.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.event.domain.EventPlanningMode;
import com.boardbuddy.boardbuddyserver.event.domain.Event;
import com.boardbuddy.boardbuddyserver.event.domain.EventParticipant;
import com.boardbuddy.boardbuddyserver.event.domain.EventStatus;
import com.boardbuddy.boardbuddyserver.event.domain.VisibilityType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.DecimalMin;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping
@RequiredArgsConstructor
public class EventsController {

    private final EventService eventService;
    private final EventConsentService eventConsentService;
    private final EventPaymentService eventPaymentService;

    // --- User-facing APIs ---

    @GetMapping("/api/events")
    public ResponseEntity<ApiResponse<List<EventResponse>>> listParties(
            @CurrentAccount Long accountId
    ) {
        List<EventResponse> response = eventService.listViewableParties(accountId).stream()
                .map(event -> EventResponse.from(
                        event,
                        eventService.getJoinedCount(event.getId()),
                        event.getOrganizerGroup().getName(),
                        eventService.getCurrentUserStatus(event.getId(), accountId)
                ))
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Parties retrieved successfully", response));
    }

    @GetMapping("/api/events/{eventId}")
    public ResponseEntity<ApiResponse<EventResponse>> getEvent(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        Event event = eventService.getEvent(accountId, eventId);
        EventResponse response = EventResponse.from(
                event,
                eventService.getJoinedCount(event.getId()),
                event.getOrganizerGroup().getName(),
                eventService.getCurrentUserStatus(event.getId(), accountId)
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Event retrieved successfully", response));
    }

    @PostMapping("/api/events/{eventId}/join")
    public ResponseEntity<ApiResponse<ParticipantResponse>> joinEvent(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        EventParticipant participant = eventService.joinEvent(accountId, eventId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Joined event successfully", ParticipantResponse.from(participant)));
    }

    @PostMapping("/api/events/{eventId}/cancel")
    public ResponseEntity<ApiResponse<ParticipantResponse>> cancelEvent(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        EventParticipant participant = eventService.cancelParticipation(accountId, eventId);
        return ResponseEntity.ok(ApiResponse.success(200, "Participation cancelled successfully", ParticipantResponse.from(participant)));
    }

    @GetMapping("/api/events/{eventId}/consents")
    public ResponseEntity<ApiResponse<ParticipantConsentResponse>> getParticipantConsents(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        ParticipantConsentResponse response = ParticipantConsentResponse.from(
                eventConsentService.getParticipantState(accountId, eventId)
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Event consents retrieved successfully", response));
    }

    @PostMapping("/api/events/{eventId}/consents/responses")
    public ResponseEntity<ApiResponse<ParticipantConsentResponse>> submitParticipantConsents(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId,
            @Valid @RequestBody SubmitConsentResponsesRequest request,
            HttpServletRequest servletRequest
    ) {
        ParticipantConsentResponse response = ParticipantConsentResponse.from(
                eventConsentService.submitResponses(
                        accountId,
                        eventId,
                        request.responses().stream().map(ConsentResponseRequest::toCommand).toList(),
                        servletRequest.getRemoteAddr(),
                        servletRequest.getHeader("User-Agent")
                )
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Event consents submitted successfully", response));
    }

    @PutMapping("/api/events/{eventId}/consents/draft")
    public ResponseEntity<ApiResponse<ParticipantConsentResponse>> saveParticipantConsentDraft(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId,
            @Valid @RequestBody SubmitConsentResponsesRequest request
    ) {
        ParticipantConsentResponse response = ParticipantConsentResponse.from(
                eventConsentService.saveDraft(
                        accountId,
                        eventId,
                        request.responses().stream().map(ConsentResponseRequest::toCommand).toList()
                )
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Event consent draft saved successfully", response));
    }

    @GetMapping("/api/events/{eventId}/payment-info")
    public ResponseEntity<ApiResponse<PaymentPolicyResponse>> getParticipantPaymentInfo(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        Event event = eventPaymentService.getParticipantPaymentInfo(accountId, eventId);
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Event payment information retrieved successfully",
                PaymentPolicyResponse.from(event)
        ));
    }

    @GetMapping("/api/events/{eventId}/refund-policy")
    public ResponseEntity<ApiResponse<RefundPolicyResponse>> getParticipantRefundPolicy(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        Event event = eventService.getEvent(accountId, eventId);
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Event cancellation policy retrieved successfully",
                RefundPolicyResponse.from(event)
        ));
    }

    @GetMapping("/api/events/{eventId}/chat-access")
    public ResponseEntity<ApiResponse<ChatAccessResponse>> getChatAccess(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        Event event = eventService.getChatAccess(accountId, eventId);
        return ResponseEntity.ok(ApiResponse.success(200, "Event chat access retrieved successfully", ChatAccessResponse.from(event)));
    }

    // --- Dashboard / Organizer APIs ---

    @GetMapping("/api/dashboard/events")
    public ResponseEntity<ApiResponse<List<EventResponse>>> listDashboardParties(
            @CurrentAccount Long accountId
    ) {
        List<EventResponse> response = eventService.listDashboardParties(accountId).stream()
                .map(event -> EventResponse.from(
                        event,
                        eventService.getJoinedCount(event.getId()),
                        event.getOrganizerGroup().getName(),
                        eventService.getCurrentUserStatus(event.getId(), accountId)
                ))
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Dashboard parties retrieved successfully", response));
    }

    @PostMapping("/api/dashboard/events")
    public ResponseEntity<ApiResponse<EventResponse>> createEvent(
            @CurrentAccount Long accountId,
            @Valid @RequestBody CreateEventRequest request
    ) {
        Event event = eventService.createEvent(accountId, request.toCommand());
        EventResponse response = EventResponse.from(
                event,
                eventService.getJoinedCount(event.getId()),
                event.getOrganizerGroup().getName(),
                eventService.getCurrentUserStatus(event.getId(), accountId)
        );
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Event created successfully", response));
    }

    @GetMapping("/api/dashboard/events/{eventId}")
    public ResponseEntity<ApiResponse<EventResponse>> getEventDashboard(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        Event event = eventService.getEventDashboard(accountId, eventId);
        EventResponse response = EventResponse.from(
                event,
                eventService.getJoinedCount(event.getId()),
                event.getOrganizerGroup().getName(),
                eventService.getCurrentUserStatus(event.getId(), accountId)
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Dashboard event retrieved successfully", response));
    }

    @GetMapping("/api/dashboard/events/{eventId}/consents")
    public ResponseEntity<ApiResponse<ConsentConfigurationResponse>> getEventConsentConfiguration(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        ConsentConfigurationResponse response = ConsentConfigurationResponse.from(
                eventConsentService.getConfiguration(accountId, eventId, true)
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Event consent configuration retrieved successfully", response));
    }

    @GetMapping("/api/dashboard/events/{eventId}/payment-policy")
    public ResponseEntity<ApiResponse<PaymentPolicyResponse>> getEventPaymentPolicy(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        Event event = eventPaymentService.getDashboardPaymentInfo(accountId, eventId);
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Event payment policy retrieved successfully",
                PaymentPolicyResponse.from(event)
        ));
    }

    @PutMapping("/api/dashboard/events/{eventId}/payment-policy")
    public ResponseEntity<ApiResponse<PaymentPolicyResponse>> configureEventPaymentPolicy(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId,
            @Valid @RequestBody PaymentPolicyRequest request
    ) {
        Event event = eventPaymentService.configure(accountId, eventId, request.toCommand());
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Event payment policy configured successfully",
                PaymentPolicyResponse.from(event)
        ));
    }

    @GetMapping("/api/dashboard/events/{eventId}/refund-policy")
    public ResponseEntity<ApiResponse<RefundPolicyResponse>> getEventRefundPolicy(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        Event event = eventPaymentService.getDashboardPaymentInfo(accountId, eventId);
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Event cancellation policy retrieved successfully",
                RefundPolicyResponse.from(event)
        ));
    }

    @PutMapping("/api/dashboard/events/{eventId}/refund-policy")
    public ResponseEntity<ApiResponse<RefundPolicyResponse>> configureEventRefundPolicy(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId,
            @Valid @RequestBody RefundPolicyRequest request
    ) {
        Event event = eventPaymentService.configureRefundPolicy(accountId, eventId, request.refundPolicy());
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Event cancellation policy configured successfully",
                RefundPolicyResponse.from(event)
        ));
    }

    @PutMapping("/api/dashboard/events/{eventId}/consents")
    public ResponseEntity<ApiResponse<ConsentConfigurationResponse>> configureEventConsents(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId,
            @Valid @RequestBody ConfigureConsentsRequest request
    ) {
        ConsentConfigurationResponse response = ConsentConfigurationResponse.from(
                eventConsentService.configure(
                        accountId,
                        eventId,
                        request.consentWindowMinutes(),
                        request.items().stream().map(ConsentItemRequest::toCommand).toList()
                )
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Event consents configured successfully", response));
    }

    @PatchMapping("/api/dashboard/events/{eventId}")
    public ResponseEntity<ApiResponse<EventResponse>> updateEvent(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId,
            @Valid @RequestBody UpdateEventRequest request
    ) {
        Event event = eventService.updateEvent(accountId, eventId, request.toCommand());
        EventResponse response = EventResponse.from(
                event,
                eventService.getJoinedCount(event.getId()),
                event.getOrganizerGroup().getName(),
                eventService.getCurrentUserStatus(event.getId(), accountId)
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Event updated successfully", response));
    }

    @DeleteMapping("/api/dashboard/events/{eventId}")
    public ResponseEntity<ApiResponse<Void>> deleteEvent(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        eventService.deleteEvent(accountId, eventId);
        return ResponseEntity.ok(ApiResponse.success(200, "Event deleted successfully"));
    }

    @GetMapping("/api/dashboard/events/{eventId}/participants")
    public ResponseEntity<ApiResponse<List<ParticipantResponse>>> listParticipants(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        List<ParticipantResponse> response = eventService.listParticipants(accountId, eventId).stream()
                .map(ParticipantResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Participants retrieved successfully", response));
    }

    @GetMapping("/api/dashboard/events/{eventId}/consent-responses")
    public ResponseEntity<ApiResponse<EventConsentService.ManagerResponseSheet>> getManagerConsentResponses(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Event consent responses retrieved successfully",
                eventConsentService.getManagerResponseSheet(accountId, eventId)
        ));
    }

    @PostMapping("/api/dashboard/events/{eventId}/consent-responses/reveal")
    public ResponseEntity<ApiResponse<EventConsentService.ManagerResponseSheet>> revealManagerConsentResponses(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId,
            @Valid @RequestBody PrivacyAccessRequest request
    ) {
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Private consent responses revealed successfully",
                eventConsentService.revealManagerResponseSheet(accountId, eventId, request.reason())
        ));
    }

    @PostMapping("/api/dashboard/events/{eventId}/consent-responses/export")
    public ResponseEntity<byte[]> exportManagerConsentResponses(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId,
            @Valid @RequestBody ConsentExportRequest request
    ) {
        EventConsentService.ConsentExport export = eventConsentService.exportManagerResponseSheet(
                accountId,
                eventId,
                request.reason(),
                request.includeSensitive(),
                request.itemIds()
        );
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + export.filename() + "\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                ))
                .contentLength(export.content().length)
                .body(export.content());
    }

    @PatchMapping("/api/dashboard/events/{eventId}/participants/{userId}")
    public ResponseEntity<ApiResponse<ParticipantResponse>> updateParticipantStatus(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId,
            @PathVariable Long userId,
            @Valid @RequestBody UpdateParticipantStatusRequest request
    ) {
        EventParticipant participant = eventService.updateParticipantStatus(accountId, eventId, userId, request.status());
        return ResponseEntity.ok(ApiResponse.success(200, "Participant status updated successfully", ParticipantResponse.from(participant)));
    }

    @PatchMapping("/api/dashboard/events/{eventId}/participants/{userId}/management")
    public ResponseEntity<ApiResponse<ParticipantResponse>> updateParticipantManagementDetails(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId,
            @PathVariable Long userId,
            @Valid @RequestBody UpdateParticipantManagementRequest request
    ) {
        EventParticipant participant = eventService.updateParticipantManagementDetails(
                accountId, eventId, userId, request.paymentStatus(), request.managerMemo()
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Participant management details updated successfully", ParticipantResponse.from(participant)));
    }

    @PatchMapping("/api/dashboard/events/{eventId}/chat-access")
    public ResponseEntity<ApiResponse<ChatAccessResponse>> updateChatAccess(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId,
            @Valid @RequestBody UpdateChatAccessRequest request
    ) {
        Event event = eventService.updateChatAccess(
                accountId, eventId, request.chatUrl(), request.chatPasscode(), request.chatInstructions()
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Event chat access updated successfully", ChatAccessResponse.from(event)));
    }

    // --- Request DTOs ---

    public record CreateEventRequest(
            @NotBlank @Size(max = 100) String title,
            String description,
            @Size(max = 50) String activityType,
            EventPlanningMode planningMode,
            LocalDateTime applicationStartsAt,
            @NotNull LocalDateTime startsAt,
            LocalDateTime endsAt,
            @Size(max = 200) String locationName,
            @Size(max = 500) String locationAddress,
            @NotNull @Min(1) Integer capacity,
            @Min(1) Integer crewMemberLimit,
            Boolean kusbfAssociated,
            @NotNull VisibilityType visibilityType,
            @NotNull JoinPolicy joinPolicy,
            @NotNull Long organizerGroupId
    ) {
        public EventService.CreateEventCommand toCommand() {
            return new EventService.CreateEventCommand(
                    title, description, activityType, planningMode, applicationStartsAt, startsAt, endsAt,
                    locationName, locationAddress, capacity, crewMemberLimit, kusbfAssociated, visibilityType, joinPolicy,
                    organizerGroupId
            );
        }
    }

    public record UpdateEventRequest(
            @Size(max = 100) String title,
            String description,
            @Size(max = 50) String activityType,
            EventPlanningMode planningMode,
            LocalDateTime applicationStartsAt,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            @Size(max = 200) String locationName,
            @Size(max = 500) String locationAddress,
            @Min(1) Integer capacity,
            @Min(1) Integer crewMemberLimit,
            Boolean kusbfAssociated,
            VisibilityType visibilityType,
            JoinPolicy joinPolicy,
            Long organizerGroupId,
            EventStatus status
    ) {
        public EventService.UpdateEventCommand toCommand() {
            return new EventService.UpdateEventCommand(
                    title, description, activityType, planningMode, applicationStartsAt, startsAt, endsAt,
                    locationName, locationAddress, capacity, crewMemberLimit, kusbfAssociated, visibilityType, joinPolicy,
                    organizerGroupId, status
            );
        }
    }

    public record UpdateParticipantStatusRequest(
            @NotNull ParticipantStatus status
    ) {}

    public record UpdateParticipantManagementRequest(
            PaymentStatus paymentStatus,
            @Size(max = 1000) String managerMemo
    ) {}

    public record UpdateChatAccessRequest(
            @Size(max = 1000) String chatUrl,
            @Size(max = 100) String chatPasscode,
            @Size(max = 1000) String chatInstructions
    ) {}

    public record ConfigureConsentsRequest(
            @Min(1) @Max(1440) Integer consentWindowMinutes,
            @NotNull @Size(max = 30) List<@Valid ConsentItemRequest> items
    ) {}

    public record ConsentItemRequest(
            @NotNull ConsentCategory category,
            @NotBlank @Size(max = 200) String title,
            @NotBlank @Size(max = 20000) String content,
            ConsentResponseType responseType,
            boolean required,
            @Min(0) int displayOrder
    ) {
        EventConsentService.ConsentItemCommand toCommand() {
            return new EventConsentService.ConsentItemCommand(
                    category,
                    title,
                    content,
                    responseType == null ? ConsentResponseType.CHECKBOX : responseType,
                    required,
                    displayOrder
            );
        }
    }

    public record SubmitConsentResponsesRequest(
            @NotNull @Size(max = 30) List<@Valid ConsentResponseRequest> responses
    ) {}

    public record PrivacyAccessRequest(
            @NotBlank @Size(min = 5, max = 300) String reason
    ) {}

    public record ConsentExportRequest(
            @NotBlank @Size(min = 5, max = 300) String reason,
            boolean includeSensitive,
            @Size(max = 30) List<@NotNull Long> itemIds
    ) {}

    public record PaymentPolicyRequest(
            boolean paymentRequired,
            @DecimalMin(value = "0.01") @Digits(integer = 10, fraction = 2) BigDecimal participationFee,
            @Size(min = 3, max = 3) String paymentCurrency,
            @Size(max = 100) String bankName,
            @Size(max = 100) String bankAccountNumber,
            @Size(max = 100) String bankAccountHolder,
            LocalDateTime paymentDeadlineAt,
            @Size(max = 20000) String paymentInstructions,
            @Size(max = 20000) String refundPolicy
    ) {
        EventPaymentService.PaymentPolicyCommand toCommand() {
            return new EventPaymentService.PaymentPolicyCommand(
                    paymentRequired,
                    participationFee,
                    paymentCurrency,
                    bankName,
                    bankAccountNumber,
                    bankAccountHolder,
                    paymentDeadlineAt,
                    paymentInstructions,
                    refundPolicy
            );
        }
    }

    public record RefundPolicyRequest(
            @Size(max = 20000) String refundPolicy
    ) {}

    public record ConsentResponseRequest(
            @NotNull Long consentItemId,
            @Min(1) int documentVersion,
            @NotBlank @Size(min = 64, max = 64) String contentHash,
            Boolean agreed,
            @Size(max = 5000) String responseText
    ) {
        EventConsentService.ConsentResponseCommand toCommand() {
            return new EventConsentService.ConsentResponseCommand(
                    consentItemId,
                    documentVersion,
                    contentHash,
                    agreed,
                    responseText
            );
        }
    }

    // --- Response DTOs ---

    public record EventResponse(
            Long id,
            String eventCode,
            String title,
            String description,
            String activityType,
            EventPlanningMode planningMode,
            LocalDateTime applicationStartsAt,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            String locationName,
            String locationAddress,
            Integer capacity,
            Integer crewMemberLimit,
            Integer consentWindowMinutes,
            Boolean paymentRequired,
            BigDecimal participationFee,
            String paymentCurrency,
            LocalDateTime paymentDeadlineAt,
            Boolean kusbfAssociated,
            EventStatus status,
            VisibilityType visibilityType,
            JoinPolicy joinPolicy,
            Long createdByUserId,
            Long organizerGroupId,
            String organizerGroupName,
            Long joinedCount,
            ParticipantStatus currentUserStatus
    ) {
        public static EventResponse from(Event event, Long joinedCount, String organizerGroupName, ParticipantStatus currentUserStatus) {
            return new EventResponse(
                    event.getId(),
                    event.getPublicCode(),
                    event.getTitle(),
                    event.getDescription(),
                    event.getActivityType(),
                    event.getPlanningMode(),
                    event.getApplicationStartsAt(),
                    event.getStartsAt(),
                    event.getEndsAt(),
                    event.getLocationName(),
                    event.getLocationAddress(),
                    event.getCapacity(),
                    event.getCrewMemberLimit(),
                    event.getConsentWindowMinutes(),
                    event.isPaymentRequired(),
                    event.getParticipationFee(),
                    event.getPaymentCurrency(),
                    event.getPaymentDeadlineAt(),
                    event.isKusbfAssociated(),
                    event.getStatus(),
                    event.getVisibilityType(),
                    event.getJoinPolicy(),
                    event.getCreatedByUserId(),
                    event.getOrganizerGroup().getId(),
                    organizerGroupName,
                    joinedCount,
                    currentUserStatus
            );
        }
    }

    public record ParticipantResponse(
            Long id,
            String participantCode,
            Long eventId,
            Long userId,
            ParticipantStatus status,
            PaymentStatus paymentStatus,
            String managerMemo,
            LocalDateTime joinedAt,
            LocalDateTime cancelledAt,
            LocalDateTime consentDueAt,
            LocalDateTime consentCompletedAt,
            String cancellationReason
    ) {
        public static ParticipantResponse from(EventParticipant participant) {
            return new ParticipantResponse(
                    participant.getId(),
                    participant.getPublicCode(),
                    participant.getEvent().getId(),
                    participant.getAccount().getId(),
                    participant.getStatus(),
                    participant.getPaymentStatus(),
                    participant.getManagerMemo(),
                    participant.getJoinedAt(),
                    participant.getCancelledAt(),
                    participant.getConsentDueAt(),
                    participant.getConsentCompletedAt(),
                    participant.getCancellationReason()
            );
        }
    }

    public record ConsentConfigurationResponse(
            Integer consentWindowMinutes,
            List<ConsentItemResponse> items
    ) {
        static ConsentConfigurationResponse from(EventConsentService.ConsentConfiguration configuration) {
            return new ConsentConfigurationResponse(
                    configuration.consentWindowMinutes(),
                    configuration.items().stream().map(ConsentItemResponse::from).toList()
            );
        }
    }

    public record ConsentItemResponse(
            Long id,
            String consentItemCode,
            ConsentCategory category,
            String title,
            String content,
            String contentHash,
            ConsentResponseType responseType,
            boolean required,
            int displayOrder,
            int documentVersion
    ) {
        static ConsentItemResponse from(EventConsentItem item) {
            return new ConsentItemResponse(
                    item.getId(),
                    item.getPublicCode(),
                    item.getCategory(),
                    item.getTitle(),
                    item.getContent(),
                    item.getContentHash(),
                    item.getResponseType(),
                    item.isRequired(),
                    item.getDisplayOrder(),
                    item.getDocumentVersion()
            );
        }
    }

    public record ConsentAnswerResponse(
            Long consentItemId,
            Boolean agreed,
            String responseText,
            int documentVersion,
            String contentHash,
            LocalDateTime respondedAt
    ) {
        static ConsentAnswerResponse from(EventParticipantConsent response) {
            return new ConsentAnswerResponse(
                    response.getConsentItem().getId(),
                    response.getAgreed(),
                    response.getResponseText(),
                    response.getDocumentVersion(),
                    response.getContentHash(),
                    response.getRespondedAt()
            );
        }
    }

    public record ConsentDraftResponse(
            Long consentItemId,
            Boolean agreed,
            String responseText,
            int documentVersion,
            String contentHash,
            LocalDateTime updatedAt
    ) {
        static ConsentDraftResponse from(EventParticipantConsentDraft draft) {
            return new ConsentDraftResponse(
                    draft.getConsentItem().getId(),
                    draft.getAgreed(),
                    draft.getResponseText(),
                    draft.getDocumentVersion(),
                    draft.getContentHash(),
                    draft.getUpdatedAt()
            );
        }
    }

    public record PaymentPolicyResponse(
            boolean paymentRequired,
            BigDecimal participationFee,
            String paymentCurrency,
            String bankName,
            String bankAccountNumber,
            String bankAccountHolder,
            LocalDateTime paymentDeadlineAt,
            String paymentInstructions,
            String refundPolicy
    ) {
        static PaymentPolicyResponse from(Event event) {
            return new PaymentPolicyResponse(
                    event.isPaymentRequired(),
                    event.getParticipationFee(),
                    event.getPaymentCurrency(),
                    event.getBankName(),
                    event.getBankAccountNumber(),
                    event.getBankAccountHolder(),
                    event.getPaymentDeadlineAt(),
                    event.getPaymentInstructions(),
                    event.getRefundPolicy()
            );
        }
    }

    public record RefundPolicyResponse(String refundPolicy) {
        static RefundPolicyResponse from(Event event) {
            return new RefundPolicyResponse(event.getRefundPolicy());
        }
    }

    public record ParticipantConsentResponse(
            ParticipantStatus participantStatus,
            LocalDateTime consentDueAt,
            LocalDateTime consentCompletedAt,
            List<ConsentItemResponse> items,
            List<ConsentAnswerResponse> responses,
            List<ConsentDraftResponse> drafts
    ) {
        static ParticipantConsentResponse from(EventConsentService.ParticipantConsentState state) {
            return new ParticipantConsentResponse(
                    state.participant().getStatus(),
                    state.participant().getConsentDueAt(),
                    state.participant().getConsentCompletedAt(),
                    state.items().stream().map(ConsentItemResponse::from).toList(),
                    state.responses().stream().map(ConsentAnswerResponse::from).toList(),
                    state.drafts().stream().map(ConsentDraftResponse::from).toList()
            );
        }
    }

    public record ChatAccessResponse(
            String chatUrl,
            String chatPasscode,
            String chatInstructions
    ) {
        public static ChatAccessResponse from(Event event) {
            return new ChatAccessResponse(event.getChatUrl(), event.getChatPasscode(), event.getChatInstructions());
        }
    }
}
