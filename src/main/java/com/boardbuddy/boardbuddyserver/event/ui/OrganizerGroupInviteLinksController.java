package com.boardbuddy.boardbuddyserver.event.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.event.application.OrganizerGroupInviteLinkService;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInviteLink;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership;
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole;
import com.boardbuddy.boardbuddyserver.event.domain.OrganizerInviteEligibilityPolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

@RestController
@RequestMapping("/api/organizer-group-invite-links")
@RequiredArgsConstructor
public class OrganizerGroupInviteLinksController {

    private final OrganizerGroupInviteLinkService inviteLinkService;

    @PostMapping("/preview")
    public ResponseEntity<ApiResponse<InviteLinkPreviewResponse>> preview(
            @CurrentAccount Long accountId,
            @Valid @RequestBody InviteTokenRequest request
    ) {
        OrganizerGroupInviteLinkService.InviteLinkPreview preview =
                inviteLinkService.preview(accountId, request.token());
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Organizer group invitation link preview retrieved",
                InviteLinkPreviewResponse.from(preview, inviteLinkService.statusOf(preview.link()))
        ));
    }

    @PostMapping("/accept")
    public ResponseEntity<ApiResponse<InviteLinkAcceptanceResponse>> accept(
            @CurrentAccount Long accountId,
            @Valid @RequestBody InviteTokenRequest request
    ) {
        EventOrganizerGroupMembership membership = inviteLinkService.accept(accountId, request.token());
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Organizer group invitation accepted",
                InviteLinkAcceptanceResponse.from(membership)
        ));
    }

    public record InviteTokenRequest(
            @NotBlank @Size(min = 20, max = 200) String token
    ) {}

    public record InviteLinkPreviewResponse(
            String inviteLinkCode,
            Long groupId,
            String groupName,
            EventOrganizerGroupRole proposedRole,
            OrganizerInviteEligibilityPolicy eligibilityPolicy,
            LocalDateTime expiresAt,
            Integer maxUses,
            Integer usedCount,
            String status,
            boolean eligible,
            String eligibilityReason
    ) {
        static InviteLinkPreviewResponse from(
                OrganizerGroupInviteLinkService.InviteLinkPreview preview,
                String status
        ) {
            EventOrganizerGroupInviteLink link = preview.link();
            return new InviteLinkPreviewResponse(
                    link.getPublicCode(),
                    link.getEventOrganizerGroup().getId(),
                    link.getEventOrganizerGroup().getName(),
                    link.getProposedRole(),
                    link.getEligibilityPolicy(),
                    link.getExpiresAt(),
                    link.getMaxUses(),
                    link.getUsedCount(),
                    status,
                    preview.eligible(),
                    preview.eligibilityReason()
            );
        }
    }

    public record InviteLinkAcceptanceResponse(
            Long membershipId,
            Long groupId,
            String groupName,
            Long crewId,
            String crewName,
            EventOrganizerGroupRole role
    ) {
        static InviteLinkAcceptanceResponse from(EventOrganizerGroupMembership membership) {
            return new InviteLinkAcceptanceResponse(
                    membership.getId(),
                    membership.getEventOrganizerGroup().getId(),
                    membership.getEventOrganizerGroup().getName(),
                    membership.getCrew().getId(),
                    membership.getCrew().getName(),
                    membership.getRole()
            );
        }
    }
}
