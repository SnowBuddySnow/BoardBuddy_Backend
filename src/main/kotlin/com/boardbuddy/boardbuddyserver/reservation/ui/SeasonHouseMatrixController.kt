package com.boardbuddy.boardbuddyserver.reservation.ui
import org.springframework.web.bind.annotation.PatchMapping

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.domain.CancelCutoffMode
import com.boardbuddy.boardbuddyserver.crew.domain.GuestApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.LateApplicationApprovalMode
import com.boardbuddy.boardbuddyserver.crew.domain.ManagerNoteCategory
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationBookingService
import com.boardbuddy.boardbuddyserver.reservation.application.SeasonHouseMatrixService
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeKind
import com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import com.boardbuddy.boardbuddyserver.reservation.application.SeasonHousePolicyService
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

@RestController
@RequestMapping("/api/crews/{crewId}/season-house")
class SeasonHouseMatrixController(
    private val matrixService: SeasonHouseMatrixService,
    private val bookingService: ReservationBookingService,
    private val policyService: SeasonHousePolicyService,
    private val usageService: com.boardbuddy.boardbuddyserver.reservation.application.SeasonUsageService
) {
    @GetMapping("/members/{membershipId}/notes/{noteId}/history")
    fun memoHistory(@PathVariable crewId: Long, @PathVariable membershipId: Long, @PathVariable noteId: Long, @CurrentAccount accountId: Long) =
        org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
            .body(ApiResponse.success(200, "Memo history", matrixService.memberNoteHistory(accountId, crewId, membershipId, noteId)))

    @GetMapping("/policy")
    fun getPolicy(@CurrentAccount accountId: Long, @PathVariable crewId: Long) =
        ApiResponse.success(200, "Season house policy", policyService.get(accountId, crewId))

    @PostMapping("/policy/preview")
    fun previewPolicy(@CurrentAccount accountId: Long, @PathVariable crewId: Long,
        @RequestBody command: SeasonHouseMatrixService.UpdatePolicyCommand) =
        ApiResponse.success(200, "Policy preview", policyService.preview(accountId, crewId, command))

    @GetMapping("/usage-summary")
    fun usageSummary(@CurrentAccount accountId: Long, @PathVariable crewId: Long,
        @RequestParam from: LocalDate, @RequestParam to: LocalDate,
        @RequestParam(defaultValue = "name") sort: String) =
        ApiResponse.success(200, "Usage summary", usageService.summary(accountId, crewId, from, to, sort))

    @GetMapping("/matrix")
    fun getMatrix(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @RequestParam from: LocalDate,
        @RequestParam to: LocalDate
    ) = ApiResponse.success(200, "Season house matrix retrieved", matrixService.getMatrix(accountId, crewId, from, to))

    @PutMapping("/policy")
    fun updatePolicy(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: UpdatePolicyRequest
    ) = ApiResponse.success(
        200,
        "Season house policy updated",
        matrixService.updatePolicy(
            accountId,
            crewId,
            SeasonHouseMatrixService.UpdatePolicyCommand(
                expectedVersion = request.expectedVersion,
                active = request.active,
                dailyCapacity = request.dailyCapacity,
                capacityLimited = request.capacityLimited,
                teachingEnabled = request.teachingEnabled,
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
                guestEnabled = request.guestEnabled,
                guestApprovalMode = request.guestApprovalMode,
                guestDailyCapacity = request.guestDailyCapacity,
                clearGuestDailyCapacity = request.clearGuestDailyCapacity,
                guestPerNightFeeKrw = request.guestPerNightFeeKrw
            )
        )
    )

    @GetMapping("/pass-plans")
    fun listPassPlans(@CurrentAccount accountId: Long, @PathVariable crewId: Long) =
        ApiResponse.success(200, "Season pass plans retrieved", matrixService.listPassPlans(accountId, crewId))

    @PostMapping("/pass-plans")
    @ResponseStatus(HttpStatus.CREATED)
    fun createPassPlan(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: CreatePassPlanRequest
    ) = ApiResponse.success(
        201,
        "Season pass plan created",
        matrixService.createPassPlan(
            accountId,
            crewId,
            SeasonHouseMatrixService.CreatePassPlanCommand(
                name = request.name,
                startsOn = request.startsOn,
                endsOn = request.endsOn,
                totalNights = request.totalNights,
                passFeeKrw = request.passFeeKrw,
                perNightFeeKrw = request.perNightFeeKrw
            )
        )
    )

    @PutMapping("/charges")
    fun upsertCharge(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: UpsertChargeRequest
    ) = ApiResponse.success(
        200,
        "Stay charge updated",
        matrixService.upsertCharge(
            accountId,
            crewId,
            SeasonHouseMatrixService.UpsertChargeCommand(
                chargeKind = request.chargeKind,
                memberSeasonPassId = request.memberSeasonPassId,
                reservationId = request.reservationId,
                amountKrw = request.amountKrw,
                paymentStatus = request.paymentStatus,
                depositorName = request.depositorName,
                note = request.note,
                checkExpectedPaymentStatus = request.checkExpectedPaymentStatus == true,
                expectedPaymentStatus = request.expectedPaymentStatus,
                expectedUpdatedAt = request.expectedUpdatedAt,
                preserveDetails = request.preserveDetails == true
            )
        )
    )

    @GetMapping("/members/{membershipId}/notes")
    fun listMemberNotes(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @PathVariable membershipId: Long
    ) = ApiResponse.success(200, "Member notes retrieved", matrixService.listMemberNotes(accountId, crewId, membershipId))

    @PostMapping("/members/{membershipId}/notes")
    @ResponseStatus(HttpStatus.CREATED)
    fun addMemberNote(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @PathVariable membershipId: Long,
        @Valid @RequestBody request: AddMemberNoteRequest
    ) = ApiResponse.success(
        201,
        "Member note created",
        matrixService.addMemberNote(
            accountId,
            crewId,
            membershipId,
            SeasonHouseMatrixService.AddManagerNoteCommand(
                category = request.category,
                occurredOn = request.occurredOn,
                penaltyDelta = request.penaltyDelta,
                content = request.content
            )
        )
    )

    @PatchMapping("/members/{membershipId}/notes/{noteId}")
    fun updateMemberNote(
        @CurrentAccount accountId: Long, @PathVariable crewId: Long, @PathVariable membershipId: Long,
        @PathVariable noteId: Long, @Valid @RequestBody request: UpdateMemberNoteRequest
    ) = ApiResponse.success(200, "Member note updated", matrixService.updateMemberNote(accountId, crewId, membershipId, noteId, request.content, request.expectedContent))

    data class UpdateMemberNoteRequest(
        @field:jakarta.validation.constraints.NotBlank @field:jakarta.validation.constraints.Size(max = 1000) val content: String,
        @field:jakarta.validation.constraints.Size(max = 1000) val expectedContent: String
    )

    @DeleteMapping("/members/{membershipId}/notes/{noteId}")
    fun deleteMemberNote(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @PathVariable membershipId: Long,
        @PathVariable noteId: Long
    ): ApiResponse<Void> {
        matrixService.deleteMemberNote(accountId, crewId, membershipId, noteId)
        return ApiResponse.success(200, "Member note deleted")
    }

    @PostMapping("/reservations/{reservationId}/approval")
    fun reviewReservation(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @PathVariable reservationId: Long,
        @RequestBody request: ReviewReservationRequest
    ) = ApiResponse.success(
        200,
        if (request.approve) "Reservation approved" else "Reservation rejected",
        ReservationApiController.ReservationResultResponse.from(
            null,
            bookingService.reviewReservation(accountId, crewId, reservationId, request.approve, request.allowCapacityOverride == true)
        )
    )

    @PostMapping("/reservations/{reservationId}/waitlist-approval")
    fun approveWaitlistReservation(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @PathVariable reservationId: Long,
        @RequestBody(required = false) request: SeasonHouseController.ApproveWaitlistRequest?
    ) = ApiResponse.success(
        200,
        "Waitlisted reservation approved",
        SeasonHouseController.WaitlistApprovalResponse.from(
            bookingService.approveWaitingBooking(
                managerId = accountId,
                crewId = crewId,
                reservationId = reservationId,
                allowCapacityOverride = request?.allowCapacityOverride == true
            )
        )
    )

    @DeleteMapping("/reservations/{reservationId}/override")
    fun managerCancelOverride(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @PathVariable reservationId: Long,
        @RequestParam(required = false) reason: String?
    ) = ApiResponse.success(
        200,
        "Reservation canceled by manager override",
        ReservationApiController.ReservationResultResponse.from(
            null,
            bookingService.managerCancelReservation(accountId, crewId, reservationId, reason)
        )
    )

    data class UpdatePolicyRequest(
        val expectedVersion: Long? = null,
        val active: Boolean? = null,
        val dailyCapacity: Int? = null,
        val capacityLimited: Boolean? = null,
        val teachingEnabled: Boolean? = null,
        val alwaysOpen: Boolean? = null,
        val openDayOfWeek: DayOfWeek? = null,
        val openTimeKst: LocalTime? = null,
        val openOffsetDays: Int? = null,
        val bookingWindowDays: Int? = null,
        val windowCountVersion: Int? = null,
        val cancelCutoffMode: CancelCutoffMode? = null,
        val cancelCutoffDayOfWeek: DayOfWeek? = null,
        val cancelCutoffDayOffset: Int? = null,
        val cancelCutoffTimeKst: LocalTime? = null,
        val lateApplicationEnabled: Boolean? = null,
        val lateApplicationApprovalMode: LateApplicationApprovalMode? = null,
        val lateApplicationSameDayBlocked: Boolean? = null,
        val guestEnabled: Boolean? = null,
        val guestApprovalMode: GuestApprovalMode? = null,
        val guestDailyCapacity: Int? = null,
        val clearGuestDailyCapacity: Boolean? = null,
        val guestPerNightFeeKrw: Int? = null
    )

    data class CreatePassPlanRequest(
        @field:NotBlank @field:Size(max = 60) val name: String,
        val startsOn: LocalDate,
        val endsOn: LocalDate,
        @field:Min(1) @field:Max(366) val totalNights: Int? = null,
        @field:Min(0) val passFeeKrw: Int = 0,
        @field:Min(0) val perNightFeeKrw: Int = 0
    )

    data class UpsertChargeRequest(
        val chargeKind: StayChargeKind,
        val memberSeasonPassId: Long? = null,
        val reservationId: Long? = null,
        @field:Min(0) val amountKrw: Int? = null,
        val paymentStatus: StayChargeStatus,
        @field:Size(max = 50) val depositorName: String? = null,
        @field:Size(max = 300) val note: String? = null,
        val checkExpectedPaymentStatus: Boolean? = null,
        val expectedPaymentStatus: StayChargeStatus? = null,
        val expectedUpdatedAt: java.time.LocalDateTime? = null,
        val preserveDetails: Boolean? = null
    )

    data class AddMemberNoteRequest(
        val category: ManagerNoteCategory = ManagerNoteCategory.GENERAL,
        val occurredOn: LocalDate? = null,
        @field:Min(-10) @field:Max(10) val penaltyDelta: Int = 0,
        @field:NotBlank @field:Size(max = 1000) val content: String
    )

    data class ReviewReservationRequest(val approve: Boolean, val allowCapacityOverride: Boolean? = null)
}
