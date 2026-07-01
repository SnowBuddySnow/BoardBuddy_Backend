package com.boardbuddy.boardbuddyserver.party.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus;
import com.boardbuddy.boardbuddyserver.party.application.PartyService;
import com.boardbuddy.boardbuddyserver.party.domain.JoinPolicy;
import com.boardbuddy.boardbuddyserver.party.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyPlanningMode;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyParticipant;
import com.boardbuddy.boardbuddyserver.party.domain.PartyStatus;
import com.boardbuddy.boardbuddyserver.party.domain.VisibilityType;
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
public class PartiesController {

    private final PartyService partyService;

    // --- User-facing APIs ---

    @GetMapping("/api/parties")
    public ResponseEntity<ApiResponse<List<PartyResponse>>> listParties(
            @CurrentAccount Long accountId
    ) {
        List<PartyResponse> response = partyService.listViewableParties(accountId).stream()
                .map(party -> PartyResponse.from(
                        party,
                        partyService.getJoinedCount(party.getId()),
                        party.getOrganizerGroup().getName(),
                        partyService.getCurrentUserStatus(party.getId(), accountId)
                ))
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Parties retrieved successfully", response));
    }

    @GetMapping("/api/parties/{partyId}")
    public ResponseEntity<ApiResponse<PartyResponse>> getParty(
            @CurrentAccount Long accountId,
            @PathVariable Long partyId
    ) {
        PartyEvent party = partyService.getParty(accountId, partyId);
        PartyResponse response = PartyResponse.from(
                party,
                partyService.getJoinedCount(party.getId()),
                party.getOrganizerGroup().getName(),
                partyService.getCurrentUserStatus(party.getId(), accountId)
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Party retrieved successfully", response));
    }

    @PostMapping("/api/parties/{partyId}/join")
    public ResponseEntity<ApiResponse<ParticipantResponse>> joinParty(
            @CurrentAccount Long accountId,
            @PathVariable Long partyId
    ) {
        PartyParticipant participant = partyService.joinParty(accountId, partyId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Joined party successfully", ParticipantResponse.from(participant)));
    }

    @PostMapping("/api/parties/{partyId}/cancel")
    public ResponseEntity<ApiResponse<ParticipantResponse>> cancelParty(
            @CurrentAccount Long accountId,
            @PathVariable Long partyId
    ) {
        PartyParticipant participant = partyService.cancelParticipation(accountId, partyId);
        return ResponseEntity.ok(ApiResponse.success(200, "Participation cancelled successfully", ParticipantResponse.from(participant)));
    }

    @GetMapping("/api/parties/{partyId}/chat-access")
    public ResponseEntity<ApiResponse<ChatAccessResponse>> getChatAccess(
            @CurrentAccount Long accountId,
            @PathVariable Long partyId
    ) {
        PartyEvent party = partyService.getChatAccess(accountId, partyId);
        return ResponseEntity.ok(ApiResponse.success(200, "Party chat access retrieved successfully", ChatAccessResponse.from(party)));
    }

    // --- Dashboard / Organizer APIs ---

    @GetMapping("/api/dashboard/parties")
    public ResponseEntity<ApiResponse<List<PartyResponse>>> listDashboardParties(
            @CurrentAccount Long accountId
    ) {
        List<PartyResponse> response = partyService.listDashboardParties(accountId).stream()
                .map(party -> PartyResponse.from(
                        party,
                        partyService.getJoinedCount(party.getId()),
                        party.getOrganizerGroup().getName(),
                        partyService.getCurrentUserStatus(party.getId(), accountId)
                ))
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Dashboard parties retrieved successfully", response));
    }

    @PostMapping("/api/dashboard/parties")
    public ResponseEntity<ApiResponse<PartyResponse>> createParty(
            @CurrentAccount Long accountId,
            @Valid @RequestBody CreatePartyRequest request
    ) {
        PartyEvent party = partyService.createParty(accountId, request.toCommand());
        PartyResponse response = PartyResponse.from(
                party,
                partyService.getJoinedCount(party.getId()),
                party.getOrganizerGroup().getName(),
                partyService.getCurrentUserStatus(party.getId(), accountId)
        );
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Party created successfully", response));
    }

    @GetMapping("/api/dashboard/parties/{partyId}")
    public ResponseEntity<ApiResponse<PartyResponse>> getPartyDashboard(
            @CurrentAccount Long accountId,
            @PathVariable Long partyId
    ) {
        PartyEvent party = partyService.getPartyDashboard(accountId, partyId);
        PartyResponse response = PartyResponse.from(
                party,
                partyService.getJoinedCount(party.getId()),
                party.getOrganizerGroup().getName(),
                partyService.getCurrentUserStatus(party.getId(), accountId)
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Dashboard party retrieved successfully", response));
    }

    @PatchMapping("/api/dashboard/parties/{partyId}")
    public ResponseEntity<ApiResponse<PartyResponse>> updateParty(
            @CurrentAccount Long accountId,
            @PathVariable Long partyId,
            @Valid @RequestBody UpdatePartyRequest request
    ) {
        PartyEvent party = partyService.updateParty(accountId, partyId, request.toCommand());
        PartyResponse response = PartyResponse.from(
                party,
                partyService.getJoinedCount(party.getId()),
                party.getOrganizerGroup().getName(),
                partyService.getCurrentUserStatus(party.getId(), accountId)
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Party updated successfully", response));
    }

    @DeleteMapping("/api/dashboard/parties/{partyId}")
    public ResponseEntity<ApiResponse<Void>> deleteParty(
            @CurrentAccount Long accountId,
            @PathVariable Long partyId
    ) {
        partyService.deleteParty(accountId, partyId);
        return ResponseEntity.ok(ApiResponse.success(200, "Party deleted successfully"));
    }

    @GetMapping("/api/dashboard/parties/{partyId}/participants")
    public ResponseEntity<ApiResponse<List<ParticipantResponse>>> listParticipants(
            @CurrentAccount Long accountId,
            @PathVariable Long partyId
    ) {
        List<ParticipantResponse> response = partyService.listParticipants(accountId, partyId).stream()
                .map(ParticipantResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Participants retrieved successfully", response));
    }

    @PatchMapping("/api/dashboard/parties/{partyId}/participants/{userId}")
    public ResponseEntity<ApiResponse<ParticipantResponse>> updateParticipantStatus(
            @CurrentAccount Long accountId,
            @PathVariable Long partyId,
            @PathVariable Long userId,
            @Valid @RequestBody UpdateParticipantStatusRequest request
    ) {
        PartyParticipant participant = partyService.updateParticipantStatus(accountId, partyId, userId, request.status());
        return ResponseEntity.ok(ApiResponse.success(200, "Participant status updated successfully", ParticipantResponse.from(participant)));
    }

    @PatchMapping("/api/dashboard/parties/{partyId}/participants/{userId}/management")
    public ResponseEntity<ApiResponse<ParticipantResponse>> updateParticipantManagementDetails(
            @CurrentAccount Long accountId,
            @PathVariable Long partyId,
            @PathVariable Long userId,
            @Valid @RequestBody UpdateParticipantManagementRequest request
    ) {
        PartyParticipant participant = partyService.updateParticipantManagementDetails(
                accountId, partyId, userId, request.paymentStatus(), request.managerMemo()
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Participant management details updated successfully", ParticipantResponse.from(participant)));
    }

    @PatchMapping("/api/dashboard/parties/{partyId}/chat-access")
    public ResponseEntity<ApiResponse<ChatAccessResponse>> updateChatAccess(
            @CurrentAccount Long accountId,
            @PathVariable Long partyId,
            @Valid @RequestBody UpdateChatAccessRequest request
    ) {
        PartyEvent party = partyService.updateChatAccess(
                accountId, partyId, request.chatUrl(), request.chatPasscode(), request.chatInstructions()
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Party chat access updated successfully", ChatAccessResponse.from(party)));
    }

    // --- Request DTOs ---

    public record CreatePartyRequest(
            @NotBlank @Size(max = 100) String title,
            String description,
            @Size(max = 50) String activityType,
            PartyPlanningMode planningMode,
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
        public PartyService.CreatePartyCommand toCommand() {
            return new PartyService.CreatePartyCommand(
                    title, description, activityType, planningMode, startsAt, endsAt,
                    locationName, locationAddress, capacity, crewMemberLimit, kusbfAssociated, visibilityType, joinPolicy,
                    organizerGroupId
            );
        }
    }

    public record UpdatePartyRequest(
            @NotBlank @Size(max = 100) String title,
            String description,
            @Size(max = 50) String activityType,
            PartyPlanningMode planningMode,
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
            PartyStatus status
    ) {
        public PartyService.UpdatePartyCommand toCommand() {
            return new PartyService.UpdatePartyCommand(
                    title, description, activityType, planningMode, startsAt, endsAt,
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

    public record PartyResponse(
            Long id,
            String title,
            String description,
            String activityType,
            PartyPlanningMode planningMode,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            String locationName,
            String locationAddress,
            Integer capacity,
            Integer crewMemberLimit,
            Boolean kusbfAssociated,
            PartyStatus status,
            VisibilityType visibilityType,
            JoinPolicy joinPolicy,
            Long createdByUserId,
            Long organizerGroupId,
            String organizerGroupName,
            Long joinedCount,
            ParticipantStatus currentUserStatus
    ) {
        public static PartyResponse from(PartyEvent party, Long joinedCount, String organizerGroupName, ParticipantStatus currentUserStatus) {
            return new PartyResponse(
                    party.getId(),
                    party.getTitle(),
                    party.getDescription(),
                    party.getActivityType(),
                    party.getPlanningMode(),
                    party.getStartsAt(),
                    party.getEndsAt(),
                    party.getLocationName(),
                    party.getLocationAddress(),
                    party.getCapacity(),
                    party.getCrewMemberLimit(),
                    party.isKusbfAssociated(),
                    party.getStatus(),
                    party.getVisibilityType(),
                    party.getJoinPolicy(),
                    party.getCreatedByUserId(),
                    party.getOrganizerGroup().getId(),
                    organizerGroupName,
                    joinedCount,
                    currentUserStatus
            );
        }
    }

    public record ParticipantResponse(
            Long id,
            Long partyEventId,
            Long userId,
            ParticipantStatus status,
            PaymentStatus paymentStatus,
            String managerMemo,
            LocalDateTime joinedAt,
            LocalDateTime cancelledAt
    ) {
        public static ParticipantResponse from(PartyParticipant participant) {
            return new ParticipantResponse(
                    participant.getId(),
                    participant.getPartyEvent().getId(),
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
        public static ChatAccessResponse from(PartyEvent party) {
            return new ChatAccessResponse(party.getChatUrl(), party.getChatPasscode(), party.getChatInstructions());
        }
    }
}
