package com.boardbuddy.boardbuddyserver.party.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.party.application.PartyService;
import com.boardbuddy.boardbuddyserver.party.domain.JoinPolicy;
import com.boardbuddy.boardbuddyserver.party.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroup;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupRole;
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

    // --- Organizer Group Management APIs ---

    @GetMapping("/api/dashboard/organizer-groups")
    public ResponseEntity<ApiResponse<List<GroupResponse>>> listOrganizerGroups(
            @CurrentAccount Long accountId
    ) {
        List<GroupResponse> response = partyService.listOrganizerGroups(accountId).stream()
                .map(GroupResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer groups retrieved successfully", response));
    }

    @GetMapping("/api/dashboard/organizer-groups/{groupId}")
    public ResponseEntity<ApiResponse<GroupResponse>> getOrganizerGroup(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId
    ) {
        PartyOrganizerGroup group = partyService.getOrganizerGroup(accountId, groupId);
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group retrieved successfully", GroupResponse.from(group)));
    }

    @GetMapping("/api/dashboard/organizer-groups/{groupId}/members")
    public ResponseEntity<ApiResponse<List<MembershipResponse>>> listGroupMembers(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId
    ) {
        List<MembershipResponse> response = partyService.getGroupMembers(accountId, groupId).stream()
                .map(MembershipResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group members retrieved successfully", response));
    }

    @PostMapping("/api/dashboard/organizer-groups/{groupId}/members")
    public ResponseEntity<ApiResponse<MembershipResponse>> addGroupMember(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId,
            @Valid @RequestBody AddMembershipRequest request
    ) {
        PartyOrganizerGroupMembership membership = partyService.addGroupMember(accountId, groupId, request.userId(), request.role());
        return ResponseEntity.ok(ApiResponse.success(200, "Member added successfully", MembershipResponse.from(membership)));
    }

    @DeleteMapping("/api/dashboard/organizer-groups/{groupId}/members/{userId}")
    public ResponseEntity<ApiResponse<Void>> deleteGroupMember(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId,
            @PathVariable Long userId
    ) {
        partyService.deleteGroupMember(accountId, groupId, userId);
        return ResponseEntity.ok(ApiResponse.success(200, "Member removed successfully"));
    }

    // --- Request DTOs ---

    public record CreatePartyRequest(
            @NotBlank @Size(max = 100) String title,
            String description,
            @Size(max = 50) String activityType,
            @NotNull LocalDateTime startsAt,
            LocalDateTime endsAt,
            @Size(max = 200) String locationName,
            @Size(max = 500) String locationAddress,
            @NotNull @Min(1) Integer capacity,
            Boolean kusbfAssociated,
            @NotNull VisibilityType visibilityType,
            @NotNull JoinPolicy joinPolicy,
            @NotNull Long organizerGroupId,
            List<Long> allowedCrewIds
    ) {
        public PartyService.CreatePartyCommand toCommand() {
            return new PartyService.CreatePartyCommand(
                    title, description, activityType, startsAt, endsAt,
                    locationName, locationAddress, capacity, kusbfAssociated, visibilityType, joinPolicy,
                    organizerGroupId, allowedCrewIds
            );
        }
    }

    public record UpdatePartyRequest(
            @NotBlank @Size(max = 100) String title,
            String description,
            @Size(max = 50) String activityType,
            @NotNull LocalDateTime startsAt,
            LocalDateTime endsAt,
            @Size(max = 200) String locationName,
            @Size(max = 500) String locationAddress,
            @NotNull @Min(1) Integer capacity,
            Boolean kusbfAssociated,
            @NotNull VisibilityType visibilityType,
            @NotNull JoinPolicy joinPolicy,
            Long organizerGroupId,
            PartyStatus status,
            List<Long> allowedCrewIds
    ) {
        public PartyService.UpdatePartyCommand toCommand() {
            return new PartyService.UpdatePartyCommand(
                    title, description, activityType, startsAt, endsAt,
                    locationName, locationAddress, capacity, kusbfAssociated, visibilityType, joinPolicy,
                    organizerGroupId, status, allowedCrewIds
            );
        }
    }

    public record UpdateParticipantStatusRequest(
            @NotNull ParticipantStatus status
    ) {}

    public record AddMembershipRequest(
            @NotNull Long userId,
            @NotNull PartyOrganizerGroupRole role
    ) {}

    // --- Response DTOs ---

    public record PartyResponse(
            Long id,
            String title,
            String description,
            String activityType,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            String locationName,
            String locationAddress,
            Integer capacity,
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
                    party.getStartsAt(),
                    party.getEndsAt(),
                    party.getLocationName(),
                    party.getLocationAddress(),
                    party.getCapacity(),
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
            LocalDateTime joinedAt,
            LocalDateTime cancelledAt
    ) {
        public static ParticipantResponse from(PartyParticipant participant) {
            return new ParticipantResponse(
                    participant.getId(),
                    participant.getPartyEvent().getId(),
                    participant.getAccount().getId(),
                    participant.getStatus(),
                    participant.getJoinedAt(),
                    participant.getCancelledAt()
            );
        }
    }

    public record GroupResponse(
            Long id,
            String name
    ) {
        public static GroupResponse from(PartyOrganizerGroup group) {
            return new GroupResponse(group.getId(), group.getName());
        }
    }

    public record MembershipResponse(
            Long id,
            Long groupId,
            Long userId,
            PartyOrganizerGroupRole role
    ) {
        public static MembershipResponse from(PartyOrganizerGroupMembership membership) {
            return new MembershipResponse(
                    membership.getId(),
                    membership.getPartyOrganizerGroup().getId(),
                    membership.getAccount().getId(),
                    membership.getRole()
            );
        }
    }
}
