package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.event.application.EventCrewCollaborationService
import com.boardbuddy.boardbuddyserver.event.application.EventCrewCollaborationService.InvitationView
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

@RestController
class EventCrewInvitationsController(private val collaboration: EventCrewCollaborationService) {
    @GetMapping("/api/dashboard/events/{eventId}/crew-invitations")
    fun list(@CurrentAccount accountId: Long, @PathVariable eventId: Long): ApiResponse<List<InvitationView>> =
        ApiResponse.success(200, "Event crew invitations retrieved", collaboration.list(accountId, eventId))

    @GetMapping("/api/dashboard/event-crew-invitations/incoming")
    fun incoming(@CurrentAccount accountId: Long): ApiResponse<List<InvitationView>> =
        ApiResponse.success(200, "Incoming event crew invitations retrieved", collaboration.incoming(accountId))

    @PostMapping("/api/dashboard/events/{eventId}/crew-invitations")
    fun invite(@CurrentAccount accountId: Long, @PathVariable eventId: Long, @RequestBody request: InviteRequest): ApiResponse<InvitationView> =
        ApiResponse.success(200, "Event crew invited", collaboration.invite(accountId, eventId, request.crewId))

    @PostMapping("/api/dashboard/events/{eventId}/crew-invitations/{invitationId}/response")
    fun respond(@CurrentAccount accountId: Long, @PathVariable eventId: Long, @PathVariable invitationId: Long,
                @RequestBody request: RespondRequest): ApiResponse<InvitationView> =
        ApiResponse.success(200, "Event crew invitation answered", collaboration.respond(accountId, eventId, invitationId, requireNotNull(request.accept)))

    @DeleteMapping("/api/dashboard/events/{eventId}/crew-invitations/{invitationId}")
    fun cancel(@CurrentAccount accountId: Long, @PathVariable eventId: Long, @PathVariable invitationId: Long): ResponseEntity<Void> {
        collaboration.cancel(accountId, eventId, invitationId)
        return ResponseEntity.noContent().build()
    }

    data class InviteRequest(val crewId: Long)
    data class RespondRequest(val accept: Boolean?)
}
