package com.boardbuddy.boardbuddyserver.developer.ui

import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.application.CrewAdminService
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole
import com.boardbuddy.boardbuddyserver.developer.application.DeveloperAccessService
import com.boardbuddy.boardbuddyserver.developer.application.DeveloperOperationsService
import com.boardbuddy.boardbuddyserver.developer.application.DeveloperOperationsService.UserChange
import com.boardbuddy.boardbuddyserver.developer.domain.DeveloperScope
import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/developer/operations")
class DeveloperOperationsController(private val operations: DeveloperOperationsService) {
    @GetMapping("/users")
    fun users(auth: Authentication, @RequestParam(defaultValue = "") query: String,
        @RequestParam(defaultValue = "25") limit: Int) = ok(operations.searchUsers(auth, query, limit))

    @GetMapping("/crews")
    fun crews(auth: Authentication, @RequestParam(defaultValue = "") query: String,
        @RequestParam(defaultValue = "0") page: Int, @RequestParam(defaultValue = "25") limit: Int) =
        ok(operations.searchCrews(auth, query, page, limit))

    @GetMapping("/crews/{crewId}")
    fun crew(auth: Authentication, @PathVariable crewId: Long) = ok(operations.getCrew(auth, crewId))

    @GetMapping("/crews/{crewId}/members")
    fun members(auth: Authentication, @PathVariable crewId: Long,
        @RequestParam(defaultValue = "0") page: Int, @RequestParam(defaultValue = "25") limit: Int) =
        ok(operations.crewMembers(auth, crewId, page, limit))

    @PostMapping("/crews")
    fun createCrew(auth: Authentication, @Valid @RequestBody r: CreateCrewRequest) =
        ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(ApiResponse.success(201, "Crew created",
            operations.createCrew(auth, r.requesterAccountId, r.expectedUserCode, r.name, r.reason)))

    @PatchMapping("/crews/{crewId}")
    fun updateCrew(auth: Authentication, @PathVariable crewId: Long, @Valid @RequestBody r: CrewUpdateRequest) =
        ok(operations.updateCrew(auth, crewId, r.expectedCrewCode, r.name, r.inviteLinkAutoJoinEnabled,
            r.verifiedSchoolAutoJoinEnabled, r.joinRequestsClosed, r.reason))

    @PostMapping("/crews/{crewId}/approval")
    fun reviewCrew(auth: Authentication, @PathVariable crewId: Long, @Valid @RequestBody r: CrewReviewRequest) =
        ok(operations.reviewCrew(auth, crewId, r.expectedCrewCode, r.decision, r.reason))

    @PutMapping("/crews/{crewId}/school-affiliation")
    fun affiliateSchool(auth: Authentication, @PathVariable crewId: Long, @Valid @RequestBody r: SchoolRequest) =
        ok(operations.affiliateSchool(auth, crewId, r.expectedCrewCode, r.schoolId, r.reason))

    @PatchMapping("/users/{accountId}/platform-admin")
    fun platformAdmin(auth: Authentication, @PathVariable accountId: Long, @Valid @RequestBody r: PlatformAdminRequest) =
        ok(operations.updateUser(auth, accountId, r.expectedUserCode, r.reason, UserChange.PlatformAdmin(r.platformAdmin!!)))

    @PatchMapping("/users/{accountId}/crews/{crewId}/role")
    fun role(auth: Authentication, @PathVariable accountId: Long, @PathVariable crewId: Long, @Valid @RequestBody r: RoleRequest) =
        ok(operations.updateUser(auth, accountId, r.expectedUserCode, r.reason, UserChange.Role(crewId, r.role)))

    @PatchMapping("/users/{accountId}/crews/{crewId}/crew-manager")
    fun manager(auth: Authentication, @PathVariable accountId: Long, @PathVariable crewId: Long, @Valid @RequestBody r: ManagerRequest) =
        ok(operations.updateUser(auth, accountId, r.expectedUserCode, r.reason, UserChange.Manager(crewId, r.crewManager!!)))

    @PatchMapping("/users/{accountId}/student-profile")
    fun student(auth: Authentication, @PathVariable accountId: Long, @Valid @RequestBody r: StudentRequest) =
        ok(operations.updateUser(auth, accountId, r.expectedUserCode, r.reason, UserChange.Student(r.displayName, r.schoolId, r.studentNumber)))

    @PatchMapping("/users/{accountId}/crew-applications/{applicationId}/approve")
    fun approve(auth: Authentication, @PathVariable accountId: Long, @PathVariable applicationId: Long, @Valid @RequestBody r: UserTargetRequest) =
        ok(operations.updateUser(auth, accountId, r.expectedUserCode, r.reason, UserChange.Approve(applicationId)))

    @GetMapping("/crews/{crewId}/invitations")
    fun invitations(auth: Authentication, @PathVariable crewId: Long) = ok(operations.listInvitations(auth, crewId))

    @PostMapping("/crews/{crewId}/invitations")
    fun createInvitation(auth: Authentication, @PathVariable crewId: Long, @Valid @RequestBody r: InvitationRequest) =
        ResponseEntity.status(201).cacheControl(CacheControl.noStore()).body(ApiResponse.success(201, "Crew invitation issued; save token now",
            operations.createInvitation(auth, crewId, r.expectedCrewCode, r.managerAccountId, r.hours, r.maxUses, r.reason)))

    @PostMapping("/crews/{crewId}/invitations/{invitationId}/revoke")
    fun revokeInvitation(auth: Authentication, @PathVariable crewId: Long, @PathVariable invitationId: String,
        @Valid @RequestBody r: CrewTargetRequest) = ok(operations.revokeInvitation(auth, crewId, r.expectedCrewCode, invitationId, r.reason))

    @GetMapping("/audits")
    fun audits(auth: Authentication, @RequestParam(defaultValue = "9223372036854775807") beforeId: Long,
        @RequestParam(defaultValue = "25") limit: Int) = ok(operations.auditLog(auth, beforeId, limit))

    data class CreateCrewRequest(@field:Positive val requesterAccountId: Long,
        @field:NotBlank val expectedUserCode: String, @field:NotBlank @field:Size(max = 50) val name: String,
        @field:NotBlank @field:Size(min = 3, max = 500) val reason: String)
    data class CrewUpdateRequest(@field:NotBlank val expectedCrewCode: String,
        @field:Size(min = 1, max = 50) val name: String? = null,
        val inviteLinkAutoJoinEnabled: Boolean? = null, val verifiedSchoolAutoJoinEnabled: Boolean? = null,
        val joinRequestsClosed: Boolean? = null, @field:NotBlank @field:Size(min = 3, max = 500) val reason: String)
    data class CrewReviewRequest(@field:NotBlank val expectedCrewCode: String, val decision: CrewAdminService.CrewApprovalDecision,
        @field:NotBlank @field:Size(min = 3, max = 500) val reason: String)
    data class SchoolRequest(@field:NotBlank val expectedCrewCode: String, @field:Positive val schoolId: Long,
        @field:NotBlank @field:Size(min = 3, max = 500) val reason: String)
    data class PlatformAdminRequest(@field:NotBlank val expectedUserCode: String, @field:NotNull val platformAdmin: Boolean?,
        @field:NotBlank @field:Size(min = 3, max = 500) val reason: String)
    data class RoleRequest(@field:NotBlank val expectedUserCode: String, val role: CrewRole,
        @field:NotBlank @field:Size(min = 3, max = 500) val reason: String)
    data class ManagerRequest(@field:NotBlank val expectedUserCode: String, @field:NotNull val crewManager: Boolean?,
        @field:NotBlank @field:Size(min = 3, max = 500) val reason: String)
    data class StudentRequest(@field:NotBlank val expectedUserCode: String,
        @field:NotBlank @field:Size(max = 50) val displayName: String,
        @field:Positive val schoolId: Long, @field:NotBlank @field:Size(max = 30) val studentNumber: String,
        @field:NotBlank @field:Size(min = 3, max = 500) val reason: String)
    data class UserTargetRequest(@field:NotBlank val expectedUserCode: String,
        @field:NotBlank @field:Size(min = 3, max = 500) val reason: String)
    data class InvitationRequest(@field:NotBlank val expectedCrewCode: String, @field:Positive val managerAccountId: Long,
        @field:Min(1) @field:Max(168) val hours: Int = 72,
        @field:Min(1) @field:Max(500) val maxUses: Int = 50,
        @field:NotBlank @field:Size(min = 3, max = 500) val reason: String)
    data class CrewTargetRequest(@field:NotBlank val expectedCrewCode: String,
        @field:NotBlank @field:Size(min = 3, max = 500) val reason: String)
}

data class ReasonRequest(@field:NotBlank @field:Size(min = 3, max = 500) val reason: String)
private fun <T> ok(value: T): ResponseEntity<ApiResponse<T>> =
    ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(200, "Developer operation completed", value))
