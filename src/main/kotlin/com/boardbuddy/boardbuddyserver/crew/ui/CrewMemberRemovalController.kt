package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.application.CrewMemberRemovalService
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/crews/{crewId}/memberships/{membershipId}")
class CrewMemberRemovalController(private val service: CrewMemberRemovalService) {
    @GetMapping("/removal-impact")
    fun impact(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @PathVariable membershipId: Long) =
        ApiResponse.success(200, "Crew removal impact", service.impact(accountId, crewId, membershipId))

    @PostMapping("/removal")
    fun remove(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @PathVariable membershipId: Long,
        @Valid @RequestBody request: RemovalRequest) =
        ApiResponse.success(200, "Crew membership ended", service.remove(accountId, crewId, membershipId, request.reason))

    data class RemovalRequest(@field:NotBlank @field:Size(max = 300) val reason: String)
}
