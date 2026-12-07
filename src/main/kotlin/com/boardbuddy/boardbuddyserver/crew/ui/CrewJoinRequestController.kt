package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.application.CrewJoinRequestService
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class CrewJoinRequestController(private val joinRequests: CrewJoinRequestService) {
    @PutMapping("/api/crews/{crewId}/join-requests")
    fun update(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @RequestBody request: CrewJoinRequestService.Command) =
        ApiResponse.success(200, "Crew join requests updated", joinRequests.update(accountId, crewId, request))
}
