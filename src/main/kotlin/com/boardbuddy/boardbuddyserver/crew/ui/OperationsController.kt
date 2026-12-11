package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.application.CrewPermissionService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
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

    @GetMapping("/crews/{crewId}/members")
    fun listCrewMembers(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long
    ): ResponseEntity<ApiResponse<List<CrewMemberAccessResponse>>> {
        val members = crewPermissionService.listCrewMemberAccess(accountId, crewId).map { member ->
            CrewMemberAccessResponse(
                member.accountId, member.displayName, member.crewRole.name, member.membershipId, member.joinedAt, member.phoneNumber
            )
        }
        return ResponseEntity.ok(ApiResponse.success(200, "Crew access retrieved", members))
    }

    data class CrewMemberAccessResponse(
        val accountId: Long?,
        val displayName: String?,
        val crewRole: String,
        val membershipId: Long? = null,
        val joinedAt: java.time.LocalDateTime? = null,
        val phoneNumber: String? = null
    )

    data class OperationsContextResponse(
        val permissions: List<String>
    ) {
        fun canOperate(): Boolean {
            return permissions.isNotEmpty()
        }
    }
}
