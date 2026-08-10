package com.boardbuddy.boardbuddyserver.event.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.event.application.OrganizerGroupService;
import com.boardbuddy.boardbuddyserver.event.application.OrganizerGroupInviteLinkService;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupCrew;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInvitation;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInviteLink;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole;
import com.boardbuddy.boardbuddyserver.event.domain.OrganizerInviteEligibilityPolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class OrganizerGroupsController {

    private final OrganizerGroupService organizerGroupService;
    private final OrganizerGroupInviteLinkService organizerGroupInviteLinkService;

    @GetMapping("/organizer-groups")
    public ResponseEntity<ApiResponse<List<GroupResponse>>> listGroups(@CurrentAccount Long accountId) {
        List<GroupResponse> response = organizerGroupService.listForAccount(accountId).stream()
                .map(GroupResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer groups retrieved successfully", response));
    }

    @PostMapping("/organizer-groups")
    public ResponseEntity<ApiResponse<GroupResponse>> createGroup(
            @CurrentAccount Long accountId,
            @Valid @RequestBody CreateGroupRequest request
    ) {
        EventOrganizerGroup group = organizerGroupService.create(accountId, request.name());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Organizer group created successfully", GroupResponse.from(group)));
    }

    @GetMapping("/organizer-groups/{groupId}")
    public ResponseEntity<ApiResponse<GroupResponse>> getGroup(@CurrentAccount Long accountId, @PathVariable Long groupId) {
        EventOrganizerGroup group = organizerGroupService.getVisibleGroup(accountId, groupId);
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group retrieved successfully", GroupResponse.from(group)));
    }

    @GetMapping("/organizer-groups/{groupId}/members")
    public ResponseEntity<ApiResponse<List<MembershipResponse>>> listMembers(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId
    ) {
        List<MembershipResponse> response = organizerGroupService.listMembers(accountId, groupId).stream()
                .map(membership -> MembershipResponse.from(
                        membership,
                        organizerGroupService.getMemberDisplayName(membership)
                ))
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group members retrieved successfully", response));
    }

    @GetMapping("/organizer-groups/{groupId}/direct-add-candidates")
    public ResponseEntity<ApiResponse<List<DirectAddCandidateResponse>>> searchDirectAddCandidates(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId,
            @RequestParam(defaultValue = "") String query
    ) {
        List<DirectAddCandidateResponse> response = organizerGroupService
                .searchDirectAddCandidates(accountId, groupId, query)
                .stream()
                .map(DirectAddCandidateResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Direct-add candidates retrieved", response));
    }

    @PostMapping("/organizer-groups/{groupId}/members")
    public ResponseEntity<ApiResponse<MembershipResponse>> addMemberDirectly(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId,
            @Valid @RequestBody DirectAddMemberRequest request
    ) {
        EventOrganizerGroupMembership membership = organizerGroupService.addMemberDirectly(
                accountId, groupId, request.accountId(), request.role()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(
                201,
                "Organizer group member added directly",
                MembershipResponse.from(membership, organizerGroupService.getMemberDisplayName(membership))
        ));
    }

    @DeleteMapping("/organizer-groups/{groupId}/members/{userId}")
    public ResponseEntity<ApiResponse<Void>> removeMember(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId,
            @PathVariable Long userId
    ) {
        organizerGroupService.removeMember(accountId, groupId, userId);
        return ResponseEntity.ok(ApiResponse.success(200, "Member removed successfully"));
    }

    @PostMapping("/organizer-groups/{groupId}/ownership/transfer")
    public ResponseEntity<ApiResponse<MembershipResponse>> transferOwnership(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId,
            @Valid @RequestBody TransferOwnershipRequest request
    ) {
        EventOrganizerGroupMembership newOwner = organizerGroupService.transferOwnership(
                accountId,
                groupId,
                request.targetAccountId()
        );
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Organizer group ownership transferred successfully",
                MembershipResponse.from(newOwner, organizerGroupService.getMemberDisplayName(newOwner))
        ));
    }

    @GetMapping("/organizer-groups/{groupId}/crews")
    public ResponseEntity<ApiResponse<List<GroupCrewResponse>>> listCrews(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId
    ) {
        List<GroupCrewResponse> response = organizerGroupService.listCrews(accountId, groupId).stream()
                .map(GroupCrewResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group crews retrieved successfully", response));
    }

    @PostMapping("/organizer-groups/{groupId}/invite-links")
    public ResponseEntity<ApiResponse<CreatedInviteLinkResponse>> createInviteLink(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId,
            @Valid @RequestBody CreateInviteLinkRequest request
    ) {
        OrganizerGroupInviteLinkService.CreatedInviteLink created = organizerGroupInviteLinkService.create(
                accountId,
                groupId,
                request.role(),
                request.eligibilityPolicy() == null
                        ? OrganizerInviteEligibilityPolicy.ASSIGNED_EVENT_MANAGER_ONLY
                        : request.eligibilityPolicy(),
                request.expiresInHours(),
                request.maxUses()
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success(
                201,
                "Organizer group invitation link created",
                CreatedInviteLinkResponse.from(
                        created,
                        organizerGroupInviteLinkService.statusOf(created.link())
                )
        ));
    }

    @GetMapping("/organizer-groups/{groupId}/invite-links")
    public ResponseEntity<ApiResponse<List<InviteLinkResponse>>> listInviteLinks(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId
    ) {
        List<InviteLinkResponse> response = organizerGroupInviteLinkService.list(accountId, groupId).stream()
                .map(link -> InviteLinkResponse.from(
                        link,
                        organizerGroupInviteLinkService.statusOf(link)
                ))
                .toList();
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Organizer group invitation links retrieved",
                response
        ));
    }

    @DeleteMapping("/organizer-groups/{groupId}/invite-links/{inviteLinkId}")
    public ResponseEntity<ApiResponse<Void>> revokeInviteLink(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId,
            @PathVariable Long inviteLinkId
    ) {
        organizerGroupInviteLinkService.revoke(accountId, groupId, inviteLinkId);
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group invitation link revoked"));
    }

    @PostMapping("/organizer-groups/{groupId}/invitations")
    public ResponseEntity<ApiResponse<InvitationResponse>> invite(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId,
            @Valid @RequestBody InviteManagerRequest request
    ) {
        EventOrganizerGroupInvitation invitation = organizerGroupService.invite(
                accountId, groupId, request.userCode(), request.role()
        );
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Crew manager invited successfully", InvitationResponse.from(invitation)));
    }

    @GetMapping("/organizer-groups/{groupId}/invitations")
    public ResponseEntity<ApiResponse<List<InvitationResponse>>> listInvitations(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId
    ) {
        List<InvitationResponse> response = organizerGroupService.listInvitations(accountId, groupId).stream()
                .map(InvitationResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group invitations retrieved successfully", response));
    }

    @DeleteMapping("/organizer-groups/{groupId}/invitations/{invitationId}")
    public ResponseEntity<ApiResponse<Void>> revokeInvitation(
            @CurrentAccount Long accountId,
            @PathVariable Long groupId,
            @PathVariable Long invitationId
    ) {
        organizerGroupService.revokeInvitation(accountId, groupId, invitationId);
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group invitation revoked"));
    }

    @GetMapping("/organizer-group-invitations")
    public ResponseEntity<ApiResponse<List<InvitationResponse>>> listMyInvitations(@CurrentAccount Long accountId) {
        List<InvitationResponse> response = organizerGroupService.listPendingForAccount(accountId).stream()
                .map(InvitationResponse::from)
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Pending organizer group invitations retrieved successfully", response));
    }

    @PostMapping("/organizer-group-invitations/{invitationId}/accept")
    public ResponseEntity<ApiResponse<MembershipResponse>> acceptInvitation(
            @CurrentAccount Long accountId,
            @PathVariable Long invitationId
    ) {
        EventOrganizerGroupMembership membership = organizerGroupService.acceptInvitation(accountId, invitationId);
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Organizer group invitation accepted",
                MembershipResponse.from(membership, organizerGroupService.getMemberDisplayName(membership))
        ));
    }

    @PostMapping("/organizer-group-invitations/{invitationId}/decline")
    public ResponseEntity<ApiResponse<Void>> declineInvitation(
            @CurrentAccount Long accountId,
            @PathVariable Long invitationId
    ) {
        organizerGroupService.declineInvitation(accountId, invitationId);
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group invitation declined"));
    }

    public record CreateGroupRequest(@NotBlank @Size(max = 100) String name) {}

    public record InviteManagerRequest(
            @NotBlank @Size(max = 30) String userCode,
            @NotNull EventOrganizerGroupRole role
    ) {}

    public record CreateInviteLinkRequest(
            @NotNull EventOrganizerGroupRole role,
            OrganizerInviteEligibilityPolicy eligibilityPolicy,
            @Min(1) @Max(720) int expiresInHours,
            @Min(1) @Max(100) Integer maxUses
    ) {}

    public record DirectAddMemberRequest(
            @NotNull Long accountId,
            @NotNull EventOrganizerGroupRole role
    ) {}

    public record TransferOwnershipRequest(@NotNull Long targetAccountId) {}

    public record DirectAddCandidateResponse(
            Long accountId,
            String displayName,
            Long crewId,
            String crewName,
            String crewRole
    ) {
        static DirectAddCandidateResponse from(OrganizerGroupService.DirectAddCandidate candidate) {
            return new DirectAddCandidateResponse(
                    candidate.accountId(),
                    candidate.displayName(),
                    candidate.crewId(),
                    candidate.crewName(),
                    candidate.crewRole().name()
            );
        }
    }

    public record GroupResponse(Long id, String groupCode, String name) {
        static GroupResponse from(EventOrganizerGroup group) {
            return new GroupResponse(group.getId(), group.getPublicCode(), group.getName());
        }
    }

    public record MembershipResponse(
            Long id,
            Long groupId,
            Long userId,
            String userName,
            Long crewId,
            String crewName,
            EventOrganizerGroupRole role
    ) {
        static MembershipResponse from(EventOrganizerGroupMembership membership, String userName) {
            return new MembershipResponse(
                    membership.getId(),
                    membership.getEventOrganizerGroup().getId(),
                    membership.getAccount().getId(),
                    userName,
                    membership.getCrew() == null ? null : membership.getCrew().getId(),
                    membership.getCrew() == null ? null : membership.getCrew().getName(),
                    membership.getRole()
            );
        }
    }

    public record GroupCrewResponse(Long id, Long crewId, String crewName) {
        static GroupCrewResponse from(EventOrganizerGroupCrew groupCrew) {
            return new GroupCrewResponse(groupCrew.getId(), groupCrew.getCrew().getId(), groupCrew.getCrew().getName());
        }
    }

    public record InvitationResponse(
            Long id,
            String invitationCode,
            Long groupId,
            String groupName,
            Long invitedAccountId,
            String invitedAccountCode,
            Long invitedCrewId,
            String invitedCrewName,
            Long invitedByAccountId,
            EventOrganizerGroupRole proposedRole,
            String status,
            LocalDateTime createdAt
    ) {
        static InvitationResponse from(EventOrganizerGroupInvitation invitation) {
            return new InvitationResponse(
                    invitation.getId(),
                    invitation.getPublicCode(),
                    invitation.getEventOrganizerGroup().getId(),
                    invitation.getEventOrganizerGroup().getName(),
                    invitation.getInvitedAccount().getId(),
                    invitation.getInvitedAccount().getPublicCode(),
                    invitation.getInvitedCrew().getId(),
                    invitation.getInvitedCrew().getName(),
                    invitation.getInvitedByAccount().getId(),
                    invitation.getProposedRole(),
                    invitation.getStatus().name(),
                    invitation.getCreatedAt()
            );
        }
    }

    public record InviteLinkResponse(
            Long id,
            String inviteLinkCode,
            Long groupId,
            String groupName,
            EventOrganizerGroupRole proposedRole,
            OrganizerInviteEligibilityPolicy eligibilityPolicy,
            LocalDateTime expiresAt,
            Integer maxUses,
            Integer usedCount,
            String status,
            LocalDateTime createdAt
    ) {
        static InviteLinkResponse from(EventOrganizerGroupInviteLink link, String status) {
            return new InviteLinkResponse(
                    link.getId(),
                    link.getPublicCode(),
                    link.getEventOrganizerGroup().getId(),
                    link.getEventOrganizerGroup().getName(),
                    link.getProposedRole(),
                    link.getEligibilityPolicy(),
                    link.getExpiresAt(),
                    link.getMaxUses(),
                    link.getUsedCount(),
                    status,
                    link.getCreatedAt()
            );
        }
    }

    public record CreatedInviteLinkResponse(
            InviteLinkResponse inviteLink,
            String token
    ) {
        static CreatedInviteLinkResponse from(
                OrganizerGroupInviteLinkService.CreatedInviteLink created,
                String status
        ) {
            return new CreatedInviteLinkResponse(
                    InviteLinkResponse.from(created.link(), status),
                    created.rawToken()
            );
        }
    }
}
