package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.application.CrewInvitationService
import com.boardbuddy.boardbuddyserver.crew.application.InvitationRateLimiter
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

@RestController
class CrewInvitationController(private val service: CrewInvitationService, private val limiter: InvitationRateLimiter) {
    @PostMapping("/api/public/crew-invitations/preview")
    fun preview(@Valid @RequestBody request: TokenRequest, servlet: HttpServletRequest): ResponseEntity<ApiResponse<CrewInvitationService.Preview>> {
        // Use the direct peer, never an untrusted X-Forwarded-For header.
        limiter.check("preview:${servlet.remoteAddr}", 600)
        return noStore(service.preview(request.token))
    }
    @PostMapping("/api/crew-invitations/accept")
    fun accept(@CurrentAccount accountId: Long, @Valid @RequestBody request: TokenRequest): ResponseEntity<ApiResponse<CrewInvitationService.Receipt>> {
        limiter.check("accept:$accountId", 15)
        return noStore(service.accept(accountId, request.token))
    }
    @GetMapping("/api/crews/{crewId}/invitations")
    fun list(@CurrentAccount accountId: Long, @PathVariable crewId: Long) = noStore(service.list(accountId, crewId))
    @PostMapping("/api/crews/{crewId}/invitations")
    fun create(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @RequestBody request: CreateRequest): ResponseEntity<ApiResponse<CrewInvitationService.Created>> {
        limiter.check("create:$accountId", 10, 3600)
        return noStore(service.create(accountId, crewId, request.expiresInHours ?: 72, request.maxUses ?: 50))
    }
    @DeleteMapping("/api/crews/{crewId}/invitations/{invitationId}")
    fun revoke(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @PathVariable invitationId: String): ResponseEntity<ApiResponse<Unit>> {
        service.revoke(accountId, crewId, invitationId)
        return noStore(Unit)
    }
    private fun <T> noStore(value: T) = ResponseEntity.ok().header("Cache-Control", "no-store").header("Referrer-Policy", "no-referrer").body(ApiResponse.success(200, "Invitation", value))
    data class TokenRequest(val token: String)
    data class CreateRequest(val expiresInHours: Int? = null, val maxUses: Int? = null)
}
