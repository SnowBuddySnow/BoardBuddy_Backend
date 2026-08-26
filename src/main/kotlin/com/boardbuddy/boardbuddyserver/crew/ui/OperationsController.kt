package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.application.CrewPermissionService
import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/operations")
class OperationsController(
    private val accountRepository: AccountRepository,
    private val crewPermissionService: CrewPermissionService
) {

    @GetMapping("/context")
    fun context(@CurrentAccount accountId: Long): ResponseEntity<ApiResponse<OperationsContextResponse>> {
        val account = accountRepository.findById(accountId)
            .orElseThrow { IllegalArgumentException("Account not found") }
        val permissions = crewPermissionService.permissionsFor(account).map { it.name }.sorted()
        return ResponseEntity.ok(ApiResponse.success(200, "Operations context retrieved", OperationsContextResponse(permissions)))
    }

    @PostMapping("/crews/{crewId}/event-managers")
    fun grantEventManager(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: EventManagerRequest
    ): ResponseEntity<ApiResponse<EventManagerAssignmentResponse>> {
        val assignment = crewPermissionService.grantEventManager(accountId, crewId, request.accountId)
        return ResponseEntity.ok(ApiResponse.success(200, "Event manager assigned", EventManagerAssignmentResponse.from(assignment)))
    }

    @GetMapping("/crews/{crewId}/members")
    fun listCrewMembers(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long
    ): ResponseEntity<ApiResponse<List<CrewMemberAccessResponse>>> {
        val members = crewPermissionService.listCrewMemberAccess(accountId, crewId).map { member ->
            CrewMemberAccessResponse(
                member.accountId, member.displayName, member.crewRole.name, member.eventManager
            )
        }
        return ResponseEntity.ok(ApiResponse.success(200, "Crew access retrieved", members))
    }

    @DeleteMapping("/crews/{crewId}/event-managers/{targetAccountId}")
    fun revokeEventManager(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @PathVariable targetAccountId: Long
    ): ResponseEntity<ApiResponse<Void>> {
        crewPermissionService.revokeEventManager(accountId, crewId, targetAccountId)
        return ResponseEntity.ok(ApiResponse.success(200, "Event manager removed"))
    }

    data class EventManagerRequest(
        @field:NotNull val accountId: Long
    )

    data class CrewMemberAccessResponse(
        val accountId: Long?,
        val displayName: String?,
        val crewRole: String,
        val eventManager: Boolean
    )

    data class EventManagerAssignmentResponse(
        val crewId: Long?,
        val accountId: Long?,
        val grantedByAccountId: Long?
    ) {
        companion object {
            fun from(assignment: CrewEventManagerAssignment): EventManagerAssignmentResponse {
                return EventManagerAssignmentResponse(
                    assignment.crew.id,
                    assignment.account.id,
                    assignment.grantedByAccount?.id
                )
            }
        }
    }

    data class OperationsContextResponse(
        val permissions: List<String>
    ) {
        fun canOperate(): Boolean {
            return permissions.isNotEmpty()
        }
    }
}
