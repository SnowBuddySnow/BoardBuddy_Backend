package com.boardbuddy.boardbuddyserver.event.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus;
import com.boardbuddy.boardbuddyserver.event.application.EventService;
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
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping
@RequiredArgsConstructor
public class EventsController {

    private final EventService eventService;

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

    // --- Response DTOs ---

    public record EventResponse(
            Long id,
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
            Long eventId,
            Long userId,
            ParticipantStatus status,
            PaymentStatus paymentStatus,
            String managerMemo,
            LocalDateTime joinedAt,
            LocalDateTime cancelledAt
    ) {
        public static ParticipantResponse from(EventParticipant participant) {
            return new ParticipantResponse(
                    participant.getId(),
                    participant.getEvent().getId(),
                    participant.getAccount().getId(),
                    participant.getStatus(),
                    participant.getPaymentStatus(),
                    participant.getManagerMemo(),
                    participant.getJoinedAt(),
                    participant.getCancelledAt()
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
