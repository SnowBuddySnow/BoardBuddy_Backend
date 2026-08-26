package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.event.application.OrganizerGroupInviteLinkService
import com.boardbuddy.boardbuddyserver.event.application.OrganizerGroupService
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroup
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupCrew
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInvitation
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupInviteLink
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupMembership
import com.boardbuddy.boardbuddyserver.event.domain.EventOrganizerGroupRole
import com.boardbuddy.boardbuddyserver.event.domain.OrganizerInviteEligibilityPolicy
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDateTime

@RestController
@RequestMapping("/api/dashboard")
class OrganizerGroupsController(
    private val organizerGroupService: OrganizerGroupService,
    private val organizerGroupInviteLinkService: OrganizerGroupInviteLinkService
) {

    @GetMapping("/organizer-groups")
    fun listGroups(@CurrentAccount accountId: Long): ResponseEntity<ApiResponse<List<GroupResponse>>> {
        val response = organizerGroupService.listForAccount(accountId).map { GroupResponse.from(it) }
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer groups retrieved successfully", response))
    }

    @PostMapping("/organizer-groups")
    fun createGroup(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: CreateGroupRequest
    ): ResponseEntity<ApiResponse<GroupResponse>> {
        val group = organizerGroupService.create(accountId, request.name)
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(ApiResponse.success(201, "Organizer group created successfully", GroupResponse.from(group)))
    }

    @GetMapping("/organizer-groups/{groupId}")
    fun getGroup(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long
    ): ResponseEntity<ApiResponse<GroupResponse>> {
        val group = organizerGroupService.getVisibleGroup(accountId, groupId)
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group retrieved successfully", GroupResponse.from(group)))
    }

    @GetMapping("/organizer-groups/{groupId}/members")
    fun listMembers(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long
    ): ResponseEntity<ApiResponse<List<MembershipResponse>>> {
        val response = organizerGroupService.listMembers(accountId, groupId).map { membership ->
            MembershipResponse.from(
                membership,
                organizerGroupService.getMemberDisplayName(membership)
            )
        }
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group members retrieved successfully", response))
    }

    @GetMapping("/organizer-groups/{groupId}/direct-add-candidates")
    fun searchDirectAddCandidates(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long,
        @RequestParam(defaultValue = "") query: String
    ): ResponseEntity<ApiResponse<List<DirectAddCandidateResponse>>> {
        val response = organizerGroupService
            .searchDirectAddCandidates(accountId, groupId, query)
            .map { DirectAddCandidateResponse.from(it) }
        return ResponseEntity.ok(ApiResponse.success(200, "Direct-add candidates retrieved", response))
    }

    @PostMapping("/organizer-groups/{groupId}/members")
    fun addMemberDirectly(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long,
        @Valid @RequestBody request: DirectAddMemberRequest
    ): ResponseEntity<ApiResponse<MembershipResponse>> {
        val membership = organizerGroupService.addMemberDirectly(
            accountId, groupId, request.accountId, request.role
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(
            ApiResponse.success(
                201,
                "Organizer group member added directly",
                MembershipResponse.from(membership, organizerGroupService.getMemberDisplayName(membership))
            )
        )
    }

    @DeleteMapping("/organizer-groups/{groupId}/members/{userId}")
    fun removeMember(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long,
        @PathVariable userId: Long
    ): ResponseEntity<ApiResponse<Void>> {
        organizerGroupService.removeMember(accountId, groupId, userId)
        return ResponseEntity.ok(ApiResponse.success(200, "Member removed successfully"))
    }

    @PostMapping("/organizer-groups/{groupId}/ownership/transfer")
    fun transferOwnership(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long,
        @Valid @RequestBody request: TransferOwnershipRequest
    ): ResponseEntity<ApiResponse<MembershipResponse>> {
        val newOwner = organizerGroupService.transferOwnership(
            accountId,
            groupId,
            request.targetAccountId
        )
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Organizer group ownership transferred successfully",
                MembershipResponse.from(newOwner, organizerGroupService.getMemberDisplayName(newOwner))
            )
        )
    }

    @GetMapping("/organizer-groups/{groupId}/crews")
    fun listCrews(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long
    ): ResponseEntity<ApiResponse<List<GroupCrewResponse>>> {
        val response = organizerGroupService.listCrews(accountId, groupId).map { GroupCrewResponse.from(it) }
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group crews retrieved successfully", response))
    }

    @PostMapping("/organizer-groups/{groupId}/invite-links")
    fun createInviteLink(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long,
        @Valid @RequestBody request: CreateInviteLinkRequest
    ): ResponseEntity<ApiResponse<CreatedInviteLinkResponse>> {
        val created = organizerGroupInviteLinkService.create(
            accountId,
            groupId,
            request.role,
            request.eligibilityPolicy ?: OrganizerInviteEligibilityPolicy.ASSIGNED_EVENT_MANAGER_ONLY,
            request.expiresInHours,
            request.maxUses
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(
            ApiResponse.success(
                201,
                "Organizer group invitation link created",
                CreatedInviteLinkResponse.from(
                    created,
                    organizerGroupInviteLinkService.statusOf(created.link)
                )
            )
        )
    }

    @GetMapping("/organizer-groups/{groupId}/invite-links")
    fun listInviteLinks(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long
    ): ResponseEntity<ApiResponse<List<InviteLinkResponse>>> {
        val response = organizerGroupInviteLinkService.list(accountId, groupId).map { link ->
            InviteLinkResponse.from(
                link,
                organizerGroupInviteLinkService.statusOf(link)
            )
        }
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Organizer group invitation links retrieved",
                response
            )
        )
    }

    @DeleteMapping("/organizer-groups/{groupId}/invite-links/{inviteLinkId}")
    fun revokeInviteLink(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long,
        @PathVariable inviteLinkId: Long
    ): ResponseEntity<ApiResponse<Void>> {
        organizerGroupInviteLinkService.revoke(accountId, groupId, inviteLinkId)
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group invitation link revoked"))
    }

    @PostMapping("/organizer-groups/{groupId}/invitations")
    fun invite(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long,
        @Valid @RequestBody request: InviteManagerRequest
    ): ResponseEntity<ApiResponse<InvitationResponse>> {
        val invitation = organizerGroupService.invite(
            accountId, groupId, request.userCode, request.role
        )
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(ApiResponse.success(201, "Crew manager invited successfully", InvitationResponse.from(invitation)))
    }

    @GetMapping("/organizer-groups/{groupId}/invitations")
    fun listInvitations(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long
    ): ResponseEntity<ApiResponse<List<InvitationResponse>>> {
        val response = organizerGroupService.listInvitations(accountId, groupId).map { InvitationResponse.from(it) }
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group invitations retrieved successfully", response))
    }

    @DeleteMapping("/organizer-groups/{groupId}/invitations/{invitationId}")
    fun revokeInvitation(
        @CurrentAccount accountId: Long,
        @PathVariable groupId: Long,
        @PathVariable invitationId: Long
    ): ResponseEntity<ApiResponse<Void>> {
        organizerGroupService.revokeInvitation(accountId, groupId, invitationId)
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group invitation revoked"))
    }

    @GetMapping("/organizer-group-invitations")
    fun listMyInvitations(@CurrentAccount accountId: Long): ResponseEntity<ApiResponse<List<InvitationResponse>>> {
        val response = organizerGroupService.listPendingForAccount(accountId).map { InvitationResponse.from(it) }
        return ResponseEntity.ok(ApiResponse.success(200, "Pending organizer group invitations retrieved successfully", response))
    }

    @PostMapping("/organizer-group-invitations/{invitationId}/accept")
    fun acceptInvitation(
        @CurrentAccount accountId: Long,
        @PathVariable invitationId: Long
    ): ResponseEntity<ApiResponse<MembershipResponse>> {
        val membership = organizerGroupService.acceptInvitation(accountId, invitationId)
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Organizer group invitation accepted",
                MembershipResponse.from(membership, organizerGroupService.getMemberDisplayName(membership))
            )
        )
    }

    @PostMapping("/organizer-group-invitations/{invitationId}/decline")
    fun declineInvitation(
        @CurrentAccount accountId: Long,
        @PathVariable invitationId: Long
    ): ResponseEntity<ApiResponse<Void>> {
        organizerGroupService.declineInvitation(accountId, invitationId)
        return ResponseEntity.ok(ApiResponse.success(200, "Organizer group invitation declined"))
    }

    data class CreateGroupRequest(
        @field:NotBlank
        @field:Size(max = 100)
        val name: String
    )

    data class InviteManagerRequest(
        @field:NotBlank
        @field:Size(max = 30)
        val userCode: String,
        @field:NotNull
        val role: EventOrganizerGroupRole
    )

    data class CreateInviteLinkRequest(
        @field:NotNull
        val role: EventOrganizerGroupRole,
        val eligibilityPolicy: OrganizerInviteEligibilityPolicy?,
        @field:Min(1)
        @field:Max(720)
        val expiresInHours: Int,
        @field:Min(1)
        @field:Max(100)
        val maxUses: Int?
    )

    data class DirectAddMemberRequest(
        @field:NotNull
        val accountId: Long,
        @field:NotNull
        val role: EventOrganizerGroupRole
    )

    data class TransferOwnershipRequest(
        @field:NotNull
        val targetAccountId: Long
    )

    data class DirectAddCandidateResponse(
        val accountId: Long,
        val displayName: String,
        val crewId: Long,
        val crewName: String,
        val crewRole: String
    ) {
        companion object {
            fun from(candidate: OrganizerGroupService.DirectAddCandidate): DirectAddCandidateResponse {
                return DirectAddCandidateResponse(
                    candidate.accountId,
                    candidate.displayName,
                    candidate.crewId,
                    candidate.crewName,
                    candidate.crewRole.name
                )
            }
        }
    }

    data class GroupResponse(
        val id: Long,
        val groupCode: String?,
        val name: String
    ) {
        companion object {
            fun from(group: EventOrganizerGroup): GroupResponse {
                return GroupResponse(group.id!!, group.publicCode, group.name)
            }
        }
    }

    data class MembershipResponse(
        val id: Long,
        val groupId: Long,
        val userId: Long,
        val userName: String,
        val crewId: Long?,
        val crewName: String?,
        val role: EventOrganizerGroupRole
    ) {
        companion object {
            fun from(membership: EventOrganizerGroupMembership, userName: String): MembershipResponse {
                return MembershipResponse(
                    membership.id!!,
                    membership.eventOrganizerGroup.id!!,
                    membership.account.id!!,
                    userName,
                    membership.crew?.id,
                    membership.crew?.name,
                    membership.role
                )
            }
        }
    }

    data class GroupCrewResponse(
        val id: Long,
        val crewId: Long,
        val crewName: String
    ) {
        companion object {
            fun from(groupCrew: EventOrganizerGroupCrew): GroupCrewResponse {
                return GroupCrewResponse(groupCrew.id!!, groupCrew.crew.id!!, groupCrew.crew.name)
            }
        }
    }

    data class InvitationResponse(
        val id: Long,
        val invitationCode: String?,
        val groupId: Long,
        val groupName: String,
        val invitedAccountId: Long,
        val invitedAccountCode: String?,
        val invitedCrewId: Long,
        val invitedCrewName: String,
        val invitedByAccountId: Long,
        val proposedRole: EventOrganizerGroupRole,
        val status: String,
        val createdAt: LocalDateTime?
    ) {
        companion object {
            fun from(invitation: EventOrganizerGroupInvitation): InvitationResponse {
                return InvitationResponse(
                    invitation.id!!,
                    invitation.publicCode,
                    invitation.eventOrganizerGroup.id!!,
                    invitation.eventOrganizerGroup.name,
                    invitation.invitedAccount.id!!,
                    invitation.invitedAccount.publicCode,
                    invitation.invitedCrew.id!!,
                    invitation.invitedCrew.name,
                    invitation.invitedByAccount.id!!,
                    invitation.proposedRole,
                    invitation.status.name,
                    invitation.createdAt
                )
            }
        }
    }

    data class InviteLinkResponse(
        val id: Long,
        val inviteLinkCode: String?,
        val groupId: Long,
        val groupName: String,
        val proposedRole: EventOrganizerGroupRole,
        val eligibilityPolicy: OrganizerInviteEligibilityPolicy,
        val expiresAt: LocalDateTime,
        val maxUses: Int?,
        val usedCount: Int,
        val status: String,
        val createdAt: LocalDateTime?
    ) {
        companion object {
            fun from(link: EventOrganizerGroupInviteLink, status: String): InviteLinkResponse {
                return InviteLinkResponse(
                    link.id!!,
                    link.publicCode,
                    link.eventOrganizerGroup.id!!,
                    link.eventOrganizerGroup.name,
                    link.proposedRole,
                    link.eligibilityPolicy,
                    link.expiresAt,
                    link.maxUses,
                    link.usedCount,
                    status,
                    link.createdAt
                )
            }
        }
    }

    data class CreatedInviteLinkResponse(
        val inviteLink: InviteLinkResponse,
        val token: String
    ) {
        companion object {
            fun from(
                created: OrganizerGroupInviteLinkService.CreatedInviteLink,
                status: String
            ): CreatedInviteLinkResponse {
                return CreatedInviteLinkResponse(
                    InviteLinkResponse.from(created.link, status),
                    created.rawToken
                )
            }
        }
    }
}
