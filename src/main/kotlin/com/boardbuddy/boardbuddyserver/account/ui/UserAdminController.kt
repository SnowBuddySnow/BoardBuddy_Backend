package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.UserAdminService
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/admin/users")
class UserAdminController(private val userAdminService: UserAdminService) {

    @GetMapping
    fun search(
        @CurrentAccount accountId: Long,
        @RequestParam(defaultValue = "") query: String,
        @RequestParam(defaultValue = "25") limit: Int?
    ): ResponseEntity<ApiResponse<List<UserAdminService.UserAdminSummary>>> {
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Users retrieved",
                userAdminService.search(accountId, query, limit)
            )
        )
    }

    @PatchMapping("/{targetAccountId}/student-profile")
    fun convertToStudent(
        @CurrentAccount accountId: Long,
        @PathVariable targetAccountId: Long,
        @Valid @RequestBody request: StudentProfileRequest
    ): ResponseEntity<ApiResponse<UserAdminService.UserAdminSummary>> {
        val user = userAdminService.convertToStudent(
            accountId, targetAccountId, request.displayName, request.schoolId, request.studentNumber
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Student profile updated", user))
    }

    @PatchMapping("/{targetAccountId}/crew-applications/{applicationId}/approve")
    fun approveCrewApplication(
        @CurrentAccount accountId: Long,
        @PathVariable targetAccountId: Long,
        @PathVariable applicationId: Long
    ): ResponseEntity<ApiResponse<UserAdminService.UserAdminSummary>> {
        val user = userAdminService.approveCrewApplication(accountId, targetAccountId, applicationId)
        return ResponseEntity.ok(ApiResponse.success(200, "Crew application approved by developer", user))
    }

    @PatchMapping("/{targetAccountId}/platform-admin")
    fun updatePlatformAdmin(
        @CurrentAccount accountId: Long,
        @PathVariable targetAccountId: Long,
        @Valid @RequestBody request: PlatformAdminRequest
    ): ResponseEntity<ApiResponse<UserAdminService.UserAdminSummary>> {
        val user = userAdminService.updatePlatformAdmin(
            accountId,
            targetAccountId,
            request.platformAdmin
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Platform admin access updated", user))
    }

    @PatchMapping("/{targetAccountId}/crews/{crewId}/role")
    fun updateCrewRole(
        @CurrentAccount accountId: Long,
        @PathVariable targetAccountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: CrewRoleRequest
    ): ResponseEntity<ApiResponse<UserAdminService.UserAdminSummary>> {
        val user = userAdminService.updateCrewRole(
            accountId,
            targetAccountId,
            crewId,
            request.role
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Crew role updated", user))
    }

    @PatchMapping("/{targetAccountId}/crews/{crewId}/crew-manager")
    fun updateCrewManager(
        @CurrentAccount accountId: Long,
        @PathVariable targetAccountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: CrewManagerRequest
    ): ResponseEntity<ApiResponse<UserAdminService.UserAdminSummary>> {
        val user = userAdminService.updateCrewManager(
            accountId,
            targetAccountId,
            crewId,
            request.crewManager
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Crew manager access updated", user))
    }

    @PatchMapping("/{targetAccountId}/crews/{crewId}/event-manager")
    fun updateEventManager(
        @CurrentAccount accountId: Long,
        @PathVariable targetAccountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: EventManagerRequest
    ): ResponseEntity<ApiResponse<UserAdminService.UserAdminSummary>> {
        val user = userAdminService.updateEventManager(
            accountId,
            targetAccountId,
            crewId,
            request.eventManager
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Event manager access updated", user))
    }

    data class StudentProfileRequest(
        @field:NotBlank @field:Size(max = 50) val displayName: String,
        @field:Positive val schoolId: Long,
        @field:NotBlank @field:Size(max = 30) val studentNumber: String
    )

    data class PlatformAdminRequest(@field:NotNull val platformAdmin: Boolean)

    data class CrewRoleRequest(@field:NotNull val role: CrewRole)

    data class CrewManagerRequest(@field:NotNull val crewManager: Boolean)

    data class EventManagerRequest(@field:NotNull val eventManager: Boolean)
}
