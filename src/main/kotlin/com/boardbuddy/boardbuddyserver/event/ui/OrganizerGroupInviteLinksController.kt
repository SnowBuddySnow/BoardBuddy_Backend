package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.event.application.OrganizerGroupInviteLinkService
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import com.boardbuddy.boardbuddyserver.event.domain.OrganizerInviteEligibilityPolicy
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDateTime

@RestController
@RequestMapping("/api/organizer-group-invite-links")
class OrganizerGroupInviteLinksController(
    private val inviteLinkService: OrganizerGroupInviteLinkService
) {

    @PostMapping("/preview")
    fun preview(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: InviteTokenRequest
    ): ResponseEntity<ApiResponse<InviteLinkPreviewResponse>> {
        val preview = inviteLinkService.preview(accountId, request.token)
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Organizer group invitation link preview retrieved",
                InviteLinkPreviewResponse.from(preview, inviteLinkService.statusOf(preview.link))
            )
        )
    }

    @PostMapping("/accept")
    fun accept(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: InviteTokenRequest
    ): ResponseEntity<ApiResponse<InviteLinkAcceptanceResponse>> {
        val membership = inviteLinkService.accept(accountId, request.token)
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Organizer group invitation accepted",
                InviteLinkAcceptanceResponse.from(membership)
            )
        )
    }

    data class InviteTokenRequest(
        @field:NotBlank
        @field:Size(min = 20, max = 200)
        val token: String
    )

    data class InviteLinkPreviewResponse(
        val inviteLinkCode: String?,
        val groupId: Long,
        val groupName: String,
        val proposedRole: EventOrganizerGroupRole,
        val eligibilityPolicy: OrganizerInviteEligibilityPolicy,
        val expiresAt: LocalDateTime,
        val maxUses: Int?,
        val usedCount: Int,
        val status: String,
        val eligible: Boolean,
        val eligibilityReason: String
    ) {
        companion object {
            fun from(
                preview: OrganizerGroupInviteLinkService.InviteLinkPreview,
                status: String
            ): InviteLinkPreviewResponse {
                val link = preview.link
                return InviteLinkPreviewResponse(
                    inviteLinkCode = link.publicCode,
                    groupId = link.eventOrganizerGroup.id!!,
                    groupName = link.eventOrganizerGroup.name,
                    proposedRole = link.proposedRole,
                    eligibilityPolicy = link.eligibilityPolicy,
                    expiresAt = link.expiresAt,
                    maxUses = link.maxUses,
                    usedCount = link.usedCount,
                    status = status,
                    eligible = preview.eligible,
                    eligibilityReason = preview.eligibilityReason
                )
            }
        }
    }

    data class InviteLinkAcceptanceResponse(
        val membershipId: Long,
        val groupId: Long,
        val groupName: String,
        val crewId: Long,
        val crewName: String,
        val role: EventOrganizerGroupRole
    ) {
        companion object {
            fun from(membership: EventOrganizerGroupMembership): InviteLinkAcceptanceResponse {
                return InviteLinkAcceptanceResponse(
                    membershipId = membership.id!!,
                    groupId = membership.eventOrganizerGroup.id!!,
                    groupName = membership.eventOrganizerGroup.name,
                    crewId = membership.crew!!.id!!,
                    crewName = membership.crew!!.name,
                    role = membership.role
                )
            }
        }
    }
}
