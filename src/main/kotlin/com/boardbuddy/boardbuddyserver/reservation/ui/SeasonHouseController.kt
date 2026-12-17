package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.domain.CancelCutoffMode
import com.boardbuddy.boardbuddyserver.crew.domain.GuestApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.LateApplicationApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.SeasonHouseBadgeColor
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationBookingService
import com.boardbuddy.boardbuddyserver.reservation.application.SeasonHouseInvitationService
import com.boardbuddy.boardbuddyserver.reservation.application.SeasonHouseService
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

@RestController
class SeasonHouseController(
    private val seasonHouseService: SeasonHouseService,
    private val invitationService: SeasonHouseInvitationService,
    private val bookingService: ReservationBookingService
) {

    @GetMapping("/api/crews/{crewId}/season-house")
    fun getHouseForCrew(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long
    ): ApiResponse<SeasonHouseService.SeasonHouseDetailView?> =
        ApiResponse.success(200, "Season house retrieved", seasonHouseService.getHouseForCrew(accountId, crewId))

    @PostMapping("/api/crews/{crewId}/season-house")
    @ResponseStatus(HttpStatus.CREATED)
    fun createHouseForCrew(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: CreateSeasonHouseRequest
    ): ApiResponse<SeasonHouseService.SeasonHouseDetailView> =
        ApiResponse.success(
            201,
            "Season house created",
            seasonHouseService.createHouseForCrew(
                accountId,
                crewId,
                SeasonHouseService.CreateSeasonHouseCommand(
                    name = request.name,
                    dailyCapacity = request.dailyCapacity,
                    capacityLimited = request.capacityLimited,
                    displayLabel = request.displayLabel,
                    badgeColor = request.badgeColor
                )
            )
        )

    @GetMapping("/api/season-houses/{seasonHouseId}")
    fun getHouse(
        @CurrentAccount accountId: Long,
        @PathVariable seasonHouseId: Long
    ): ApiResponse<SeasonHouseService.SeasonHouseDetailView> =
        ApiResponse.success(200, "Season house retrieved", seasonHouseService.getHouse(accountId, seasonHouseId))

    @PutMapping("/api/season-houses/{seasonHouseId}/policy")
    fun updateHousePolicy(
        @CurrentAccount accountId: Long,
        @PathVariable seasonHouseId: Long,
        @Valid @RequestBody request: UpdateHousePolicyRequest
    ): ApiResponse<SeasonHouseService.SeasonHouseDetailView> =
        ApiResponse.success(
            200,
            "Season house policy updated",
            seasonHouseService.updateHousePolicy(
                accountId,
                seasonHouseId,
                SeasonHouseService.UpdateHousePolicyCommand(
                    expectedVersion = request.expectedVersion,
                    name = request.name,
                    active = request.active,
                    dailyCapacity = request.dailyCapacity,
                    capacityLimited = request.capacityLimited,
                    alwaysOpen = request.alwaysOpen,
                    openDayOfWeek = request.openDayOfWeek,
                    openTimeKst = request.openTimeKst,
                    openOffsetDays = request.openOffsetDays,
                    bookingWindowDays = request.bookingWindowDays,
                    windowCountVersion = request.windowCountVersion,
                    cancelCutoffMode = request.cancelCutoffMode,
                    cancelCutoffDayOfWeek = request.cancelCutoffDayOfWeek,
                    cancelCutoffDayOffset = request.cancelCutoffDayOffset,
                    cancelCutoffTimeKst = request.cancelCutoffTimeKst,
                    lateApplicationEnabled = request.lateApplicationEnabled,
                    lateApplicationApprovalMode = request.lateApplicationApprovalMode,
                    lateApplicationSameDayBlocked = request.lateApplicationSameDayBlocked,
                    guestDailyCapacity = request.guestDailyCapacity,
                    clearGuestDailyCapacity = request.clearGuestDailyCapacity == true
                )
            )
        )

    @PutMapping("/api/season-houses/{seasonHouseId}/crews/{crewId}")
    fun updateHouseCrewLink(
        @CurrentAccount accountId: Long,
        @PathVariable seasonHouseId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: UpdateHouseCrewLinkRequest
    ): ApiResponse<SeasonHouseService.SeasonHouseDetailView> =
        ApiResponse.success(
            200,
            "Season house crew link updated",
            seasonHouseService.updateCrewLink(
                accountId,
                seasonHouseId,
                crewId,
                SeasonHouseService.UpdateHouseCrewLinkCommand(
                    expectedVersion = request.expectedVersion,
                    guaranteedCapacity = request.guaranteedCapacity,
                    displayLabel = request.displayLabel,
                    clearDisplayLabel = request.clearDisplayLabel,
                    badgeColor = request.badgeColor,
                    teachingEnabled = request.teachingEnabled,
                    guestEnabled = request.guestEnabled,
                    guestApprovalMode = request.guestApprovalMode,
                    guestPerNightFeeKrw = request.guestPerNightFeeKrw,
                    paygPerNightFeeKrw = request.paygPerNightFeeKrw
                )
            )
        )

    @DeleteMapping("/api/season-houses/{seasonHouseId}/crews/{crewId}")
    fun disconnectCrew(
        @CurrentAccount accountId: Long,
        @PathVariable seasonHouseId: Long,
        @PathVariable crewId: Long,
        @RequestParam(defaultValue = "false") cancelFutureBookings: Boolean,
        @RequestParam expectedVersion: Long
    ): ApiResponse<SeasonHouseService.SeasonHouseDetailView> =
        ApiResponse.success(
            200,
            "Crew disconnected from season house",
            seasonHouseService.disconnectCrew(accountId, seasonHouseId, crewId, cancelFutureBookings, expectedVersion)
        )

    @GetMapping("/api/season-houses/{seasonHouseId}/days/{reservationDate}")
    fun getHouseDay(
        @CurrentAccount accountId: Long,
        @PathVariable seasonHouseId: Long,
        @PathVariable reservationDate: LocalDate
    ): ApiResponse<ReservationApiController.ReservationDayResponse> =
        ApiResponse.success(
            200,
            "Reservation day found",
            ReservationApiController.ReservationDayResponse.from(
                bookingService.getReservationDayByHouse(accountId, seasonHouseId, reservationDate)
            )
        )

    @PostMapping("/api/season-houses/{seasonHouseId}/reservations/{reservationId}/approve-waitlist")
    fun approveWaitlist(
        @CurrentAccount accountId: Long,
        @PathVariable seasonHouseId: Long,
        @PathVariable reservationId: Long,
        @RequestBody(required = false) request: ApproveWaitlistRequest?
    ): ApiResponse<WaitlistApprovalResponse> {
        val result = bookingService.approveWaitingBookingByHouse(
            managerId = accountId,
            seasonHouseId = seasonHouseId,
            reservationId = reservationId,
            allowCapacityOverride = request?.allowCapacityOverride == true
        )
        return ApiResponse.success(
            200,
            "Waitlisted reservation approved",
            WaitlistApprovalResponse.from(result)
        )
    }

    @GetMapping("/api/season-houses/{seasonHouseId}/invitations")
    fun listInvitations(
        @CurrentAccount accountId: Long,
        @PathVariable seasonHouseId: Long
    ): ApiResponse<List<SeasonHouseInvitationService.InvitationView>> =
        ApiResponse.success(200, "Season house invitations retrieved", invitationService.list(accountId, seasonHouseId))

    @PostMapping("/api/season-houses/{seasonHouseId}/invitations")
    fun createInvitation(
        @CurrentAccount accountId: Long,
        @PathVariable seasonHouseId: Long,
        @Valid @RequestBody(required = false) request: CreateInvitationRequest?
    ): ResponseEntity<ApiResponse<CreateInvitationResponse>> {
        val created = invitationService.create(
            managerId = accountId,
            seasonHouseId = seasonHouseId,
            proposedGuaranteedCapacity = request?.proposedGuaranteedCapacity ?: 0,
            expiresInHours = request?.expiresInHours ?: 72
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(
            ApiResponse.success(
                201,
                "Season house invitation created",
                CreateInvitationResponse(created.invitation, created.token)
            )
        )
    }

    @DeleteMapping("/api/season-houses/{seasonHouseId}/invitations/{invitationId}")
    fun revokeInvitation(
        @CurrentAccount accountId: Long,
        @PathVariable seasonHouseId: Long,
        @PathVariable invitationId: String
    ): ApiResponse<Void> {
        invitationService.revoke(accountId, seasonHouseId, invitationId)
        return ApiResponse.success(200, "Season house invitation revoked")
    }

    @PostMapping("/api/public/season-house-invitations/preview")
    fun previewPublicInvitation(
        @Valid @RequestBody request: PublicPreviewInvitationRequest
    ): ApiResponse<SeasonHouseInvitationService.PublicPreviewView> =
        ApiResponse.success(200, "Season house invitation public preview", invitationService.previewPublic(request.token.trim()))

    @GetMapping("/api/season-house-invitations/{token}/preview")
    fun previewInvitation(
        @CurrentAccount accountId: Long,
        @PathVariable token: String
    ): ApiResponse<SeasonHouseInvitationService.PreviewView> =
        ApiResponse.success(200, "Season house invitation preview", invitationService.preview(accountId, token))

    @PostMapping("/api/season-house-invitations/{token}/accept")
    fun acceptInvitation(
        @CurrentAccount accountId: Long,
        @PathVariable token: String,
        @Valid @RequestBody(required = false) request: AcceptInvitationRequest?
    ): ApiResponse<SeasonHouseInvitationService.AcceptResult> =
        ApiResponse.success(
            200,
            "Season house invitation accepted",
            invitationService.accept(
                accountId = accountId,
                token = token,
                displayLabel = request?.displayLabel,
                badgeColor = request?.badgeColor,
                replaceEmptyExisting = request?.replaceEmptyExisting == true
            )
        )

    data class CreateSeasonHouseRequest(
        @field:NotBlank @field:Size(max = 80) val name: String,
        @field:Min(1) val dailyCapacity: Int = 12,
        val capacityLimited: Boolean = true,
        @field:Size(max = 12) val displayLabel: String? = null,
        val badgeColor: SeasonHouseBadgeColor? = null
    )

    data class UpdateHousePolicyRequest(
        val expectedVersion: Long? = null,
        @field:Size(max = 80) val name: String? = null,
        val active: Boolean? = null,
        @field:Min(1) val dailyCapacity: Int? = null,
        val capacityLimited: Boolean? = null,
        val alwaysOpen: Boolean? = null,
        val openDayOfWeek: DayOfWeek? = null,
        val openTimeKst: LocalTime? = null,
        @field:Min(0) val openOffsetDays: Int? = null,
        @field:Min(0) @field:Max(366) val bookingWindowDays: Int? = null,
        val windowCountVersion: Int? = null,
        val cancelCutoffMode: CancelCutoffMode? = null,
        val cancelCutoffDayOfWeek: DayOfWeek? = null,
        @field:Min(-7) @field:Max(1) val cancelCutoffDayOffset: Int? = null,
        val cancelCutoffTimeKst: LocalTime? = null,
        val lateApplicationEnabled: Boolean? = null,
        val lateApplicationApprovalMode: LateApplicationApprovalMode? = null,
        val lateApplicationSameDayBlocked: Boolean? = null,
        @field:Min(0) val guestDailyCapacity: Int? = null,
        val clearGuestDailyCapacity: Boolean? = null
    )

    data class UpdateHouseCrewLinkRequest(
        val expectedVersion: Long? = null,
        @field:Min(0) val guaranteedCapacity: Int? = null,
        @field:Size(max = 12) val displayLabel: String? = null,
        val clearDisplayLabel: Boolean = false,
        val badgeColor: SeasonHouseBadgeColor? = null,
        val teachingEnabled: Boolean? = null,
        val guestEnabled: Boolean? = null,
        val guestApprovalMode: GuestApprovalMode? = null,
        @field:Min(0) val guestPerNightFeeKrw: Int? = null,
        @field:Min(0) val paygPerNightFeeKrw: Int? = null
    )

    data class ApproveWaitlistRequest(
        val allowCapacityOverride: Boolean = false
    )

    data class WaitlistApprovalResponse(
        val reservation: ReservationApiController.ReservationResultResponse,
        val exceededHouseCapacity: Boolean,
        val encroachedOtherCrewQuota: Boolean
    ) {
        companion object {
            fun from(result: ReservationBookingService.WaitlistApprovalResult) = WaitlistApprovalResponse(
                reservation = ReservationApiController.ReservationResultResponse.from(null, result.booking),
                exceededHouseCapacity = result.exceededHouseCapacity,
                encroachedOtherCrewQuota = result.encroachedOtherCrewQuota
            )
        }
    }

    data class CreateInvitationRequest(
        @field:Min(0) val proposedGuaranteedCapacity: Int = 0,
        @field:Min(1) @field:Max(168) val expiresInHours: Int = 72
    )

    data class CreateInvitationResponse(
        val invitation: SeasonHouseInvitationService.InvitationView,
        val token: String
    )

    data class PublicPreviewInvitationRequest(
        @field:NotBlank val token: String
    )

    data class AcceptInvitationRequest(
        @field:Size(max = 12) val displayLabel: String? = null,
        val badgeColor: SeasonHouseBadgeColor? = null,
        val replaceEmptyExisting: Boolean = false
    )
}
