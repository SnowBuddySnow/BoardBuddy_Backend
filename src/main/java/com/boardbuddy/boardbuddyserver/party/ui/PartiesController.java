package com.boardbuddy.boardbuddyserver.party.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.party.application.PartyService;
import com.boardbuddy.boardbuddyserver.party.domain.JoinPolicy;
import com.boardbuddy.boardbuddyserver.party.domain.ParticipantStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PaymentStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroup;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupCrew;
import com.boardbuddy.boardbuddyserver.party.domain.PartyOrganizerGroupInvitation;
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

    @PostMapping("/api/dashboard/organizer-groups")
    public ResponseEntity<ApiResponse<GroupResponse>> createOrganizerGroup(
            @CurrentAccount Long accountId,
            @Valid @RequestBody CreateOrganizerGroupRequest request
    ) {
        PartyOrganizerGroup group = partyService.createOrganizerGroup(accountId, request.name());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Organizer group created successfully", GroupResponse.from(group)));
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

    @GetMapping("/api/dashboard/organizer-groups/{groupId}/crews")
    public ResponseEntity<ApiResponse<List<GroupCrewResponse>>> listGroupCrews(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId
    ) {
        List<GroupCrewResponse> response = partyService.getGroupCrews(accountId, groupId).stream()
                .map(GroupCrewResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group crews retrieved successfully", response));
    }

    @PostMapping("/api/dashboard/organizer-groups/{groupId}/invitations")
    public ResponseEntity<ApiResponse<InvitationResponse>> inviteCrewManager(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId,
            @Valid @RequestBody InviteCrewManagerRequest request
    ) {
        PartyOrganizerGroupInvitation invitation = partyService.inviteCrewManager(
                accountId, groupId, request.userId(), request.role()
        );
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Crew manager invited successfully", InvitationResponse.from(invitation)));
    }

    @GetMapping("/api/dashboard/organizer-groups/{groupId}/invitations")
    public ResponseEntity<ApiResponse<List<InvitationResponse>>> listGroupInvitations(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId
    ) {
        List<InvitationResponse> response = partyService.listGroupInvitations(accountId, groupId).stream()
                .map(InvitationResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group invitations retrieved successfully", response));
    }

    @DeleteMapping("/api/dashboard/organizer-groups/{groupId}/invitations/{invitationId}")
    public ResponseEntity<ApiResponse<Void>> revokeGroupInvitation(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId,
            @PathVariable Long invitationId
    ) {
        partyService.revokeOrganizerGroupInvitation(accountId, groupId, invitationId);
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group invitation revoked"));
    }

    @GetMapping("/api/dashboard/organizer-group-invitations")
    public ResponseEntity<ApiResponse<List<InvitationResponse>>> listMyInvitations(
            @CurrentAccount Long accountId
    ) {
        List<InvitationResponse> response = partyService.listMyPendingInvitations(accountId).stream()
                .map(InvitationResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Pending organizer group invitations retrieved successfully", response));
    }

    @PostMapping("/api/dashboard/organizer-group-invitations/{invitationId}/accept")
    public ResponseEntity<ApiResponse<MembershipResponse>> acceptInvitation(
            @CurrentAccount Long accountId,
            @PathVariable Long invitationId
    ) {
        PartyOrganizerGroupMembership membership = partyService.acceptOrganizerGroupInvitation(accountId, invitationId);
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group invitation accepted", MembershipResponse.from(membership)));
    }

    @PostMapping("/api/dashboard/organizer-group-invitations/{invitationId}/decline")
    public ResponseEntity<ApiResponse<Void>> declineInvitation(
            @CurrentAccount Long accountId,
            @PathVariable Long invitationId
    ) {
        partyService.declineOrganizerGroupInvitation(accountId, invitationId);
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group invitation declined"));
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

    public record CreateOrganizerGroupRequest(
            @NotBlank @Size(max = 100) String name
    ) {}

    public record InviteCrewManagerRequest(
            @NotNull Long userId,
            @NotNull PartyOrganizerGroupRole role
    ) {}

    public record CreatePartyRequest(
            @NotBlank @Size(max = 100) String title,
            String description,
            @Size(max = 50) String activityType,
            @NotNull LocalDateTime startsAt,
            LocalDateTime endsAt,
            @Size(max = 200) String locationName,
            @Size(max = 500) String locationAddress,
            @NotNull @Min(1) Integer capacity,
            @Min(1) Integer crewMemberLimit,
            Boolean kusbfAssociated,
            @NotNull VisibilityType visibilityType,
            @NotNull JoinPolicy joinPolicy,
            @NotNull Long organizerGroupId,
            List<Long> allowedCrewIds
    ) {
        public PartyService.CreatePartyCommand toCommand() {
            return new PartyService.CreatePartyCommand(
                    title, description, activityType, startsAt, endsAt,
                    locationName, locationAddress, capacity, crewMemberLimit, kusbfAssociated, visibilityType, joinPolicy,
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
            @Min(1) Integer crewMemberLimit,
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
                    locationName, locationAddress, capacity, crewMemberLimit, kusbfAssociated, visibilityType, joinPolicy,
                    organizerGroupId, status, allowedCrewIds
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
            Long crewId,
            String crewName,
            PartyOrganizerGroupRole role
    ) {
        public static MembershipResponse from(PartyOrganizerGroupMembership membership) {
            return new MembershipResponse(
                    membership.getId(),
                    membership.getPartyOrganizerGroup().getId(),
                    membership.getAccount().getId(),
                    membership.getCrew() == null ? null : membership.getCrew().getId(),
                    membership.getCrew() == null ? null : membership.getCrew().getName(),
                    membership.getRole()
            );
        }
    }

    public record GroupCrewResponse(
            Long id,
            Long crewId,
            String crewName
    ) {
        public static GroupCrewResponse from(PartyOrganizerGroupCrew groupCrew) {
            return new GroupCrewResponse(groupCrew.getId(), groupCrew.getCrew().getId(), groupCrew.getCrew().getName());
        }
    }

    public record InvitationResponse(
            Long id,
            Long groupId,
            String groupName,
            Long invitedAccountId,
            Long invitedCrewId,
            String invitedCrewName,
            Long invitedByAccountId,
            PartyOrganizerGroupRole proposedRole,
            String status,
            LocalDateTime createdAt
    ) {
        public static InvitationResponse from(PartyOrganizerGroupInvitation invitation) {
            return new InvitationResponse(
                    invitation.getId(),
                    invitation.getPartyOrganizerGroup().getId(),
                    invitation.getPartyOrganizerGroup().getName(),
                    invitation.getInvitedAccount().getId(),
                    invitation.getInvitedCrew().getId(),
                    invitation.getInvitedCrew().getName(),
                    invitation.getInvitedByAccount().getId(),
                    invitation.getProposedRole(),
                    invitation.getStatus().name(),
                    invitation.getCreatedAt()
            );
        }
    }
}
