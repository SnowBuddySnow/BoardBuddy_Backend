package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.application.InvitationRateLimiter
import com.boardbuddy.boardbuddyserver.reservation.application.GuestInvitationService
import com.boardbuddy.boardbuddyserver.reservation.domain.GuestInvitationTargetType
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/guest-invitations")
class GuestInvitationController(
    private val service: GuestInvitationService,
    private val limiter: InvitationRateLimiter
) {
    @PostMapping
    fun create(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: CreateRequest
    ): ResponseEntity<ApiResponse<GuestInvitationService.Created>> {
        limiter.check("guest-invite-create:$accountId", 30, 3600)
        return noStore(
            service.create(
                accountId = accountId,
                targetType = request.targetType,
                crewId = request.crewId,
                eventId = request.eventId,
                expiresInHours = request.expiresInHours ?: 72
            )
        )
    }

    @GetMapping
    fun list(
        @CurrentAccount accountId: Long,
        @RequestParam targetType: GuestInvitationTargetType,
        @RequestParam(required = false) crewId: Long?,
        @RequestParam(required = false) eventId: Long?
    ): ResponseEntity<ApiResponse<List<GuestInvitationService.InvitationView>>> {
        return noStore(service.listMine(accountId, targetType, crewId, eventId))
    }

    @DeleteMapping("/{invitationId}")
    fun revoke(
        @CurrentAccount accountId: Long,
        @PathVariable invitationId: String
    ): ResponseEntity<ApiResponse<Unit>> {
        service.revoke(accountId, invitationId)
        return noStore(Unit)
    }

    @PostMapping("/redeem")
    fun redeem(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: RedeemRequest
    ): ResponseEntity<ApiResponse<GuestInvitationService.Redeemed>> {
        limiter.check("guest-invite-redeem:$accountId", 30)
        return noStore(service.redeem(accountId, request.token))
    }

    private fun <T> noStore(value: T) =
        ResponseEntity.ok()
            .header("Cache-Control", "no-store")
            .header("Referrer-Policy", "no-referrer")
            .body(ApiResponse.success(200, "Guest invitation", value))

    data class CreateRequest(
        val targetType: GuestInvitationTargetType,
        val crewId: Long? = null,
        val eventId: Long? = null,
        val expiresInHours: Int? = null
    )

    data class RedeemRequest(
        @field:NotBlank
        val token: String = ""
    )
}
