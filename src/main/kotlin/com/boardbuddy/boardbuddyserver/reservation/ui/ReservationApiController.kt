package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.common.model.PaymentStatus
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationBookingResult
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationBookingService
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationDayView
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationBooking
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationStatus
import jakarta.validation.Valid
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

@RestController
@RequestMapping("/api/crews/{crewId}/reservations")
class ReservationApiController(
    private val reservationBookingService: ReservationBookingService,
    private val flags: FeatureFlags
) {

    data class AdmissionRequest(val date: LocalDate, val guestId: Long? = null,
        val action: ApplicationAdmissionService.Action = ApplicationAdmissionService.Action.JOIN)

    private fun requireProxyAllowed(guestId: Long?) {
        if (guestId != null && flags.isEnabled(ReleaseFlags.SEASON_GUEST_SELF_BOOKING)) {
            throw com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException("게스트는 초대 링크에서 본인 인증 후 직접 예약해 주세요.")
        }
    }

    @PostMapping("/admission")
    fun admission(@PathVariable crewId: Long, @CurrentAccount accountId: Long, @RequestBody request: AdmissionRequest): ResponseEntity<ApiResponse<ApplicationAdmissionService.View>> {
        if (request.action != ApplicationAdmissionService.Action.LEAVE) requireProxyAllowed(request.guestId)
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(ApiResponse.success(200,
            "Application queue", reservationBookingService.admissionStatus(accountId, crewId, request.date, request.guestId, request.action)))
    }

    @PostMapping
    fun reserve(
        @PathVariable crewId: Long,
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: ReservationCreateRequest,
        @org.springframework.web.bind.annotation.RequestHeader(ApplicationAdmissionService.TICKET_HEADER, required = false) admissionTicket: String?
    ): ResponseEntity<ApiResponse<ReservationCreateResponse>> {
        requireProxyAllowed(request.guestId)
        // The waiting room meters whole requests; capacity is still decided per date below.
        reservationBookingService.requireAdmission(accountId, crewId, admissionTicket)
        val results = request.dates.map { date ->
            reserveOneDate(crewId, accountId, request.guestId, date, request.stayPolicyVersion)
        }
        if (request.phoneSharingConsent && request.guestId == null) {
            results.mapNotNull { it.reservationId }.forEach { reservationBookingService.sharePhoneForStay(accountId, it) }
        }

        val response = ReservationCreateResponse(crewId, accountId, results)
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(ApiResponse.success(201, "Reservation request processed", response))
    }

    @DeleteMapping("/{reservationId}")
    fun cancel(
        @PathVariable crewId: Long,
        @PathVariable reservationId: Long,
        @CurrentAccount accountId: Long
    ): ResponseEntity<ApiResponse<ReservationResultResponse>> {
        val result = reservationBookingService.cancelReservation(accountId, crewId, reservationId)
        return ResponseEntity.ok(
            ApiResponse.success(200, "Reservation canceled", ReservationResultResponse.from(null, result))
        )
    }

    @PatchMapping("/{reservationId}/management")
    fun updateManagementDetails(
        @PathVariable crewId: Long,
        @PathVariable reservationId: Long,
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: UpdateReservationManagementRequest
    ): ResponseEntity<ApiResponse<ReservationManagementResponse>> {
        val (booking, paymentStatus) = reservationBookingService.updateReservationManagementDetails(
            accountId,
            crewId,
            reservationId,
            request.paymentStatus,
            request.managerMemo, request.expectedManagerMemo
        )
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Reservation management details updated",
                ReservationManagementResponse.from(booking, paymentStatus)
            )
        )
    }

    @PostMapping("/{reservationId}/teaching")
    fun requestTeaching(
        @PathVariable crewId: Long,
        @PathVariable reservationId: Long,
        @CurrentAccount accountId: Long
    ): ResponseEntity<ApiResponse<Void>> {
        reservationBookingService.updateTeachingRequest(accountId, crewId, reservationId, true)
        return ResponseEntity.ok(ApiResponse.success(200, "Teaching requested", null))
    }

    @DeleteMapping("/{reservationId}/teaching")
    fun withdrawTeaching(
        @PathVariable crewId: Long,
        @PathVariable reservationId: Long,
        @CurrentAccount accountId: Long
    ): ResponseEntity<ApiResponse<Void>> {
        reservationBookingService.updateTeachingRequest(accountId, crewId, reservationId, false)
        return ResponseEntity.ok(ApiResponse.success(200, "Teaching request withdrawn", null))
    }

    @GetMapping("/{reservationId}/memo-history")
    fun memoHistory(@PathVariable crewId: Long, @PathVariable reservationId: Long, @CurrentAccount accountId: Long) =
        org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
            .body(ApiResponse.success(200, "Memo history", reservationBookingService.reservationMemoHistory(accountId, crewId, reservationId)))

    @GetMapping("/days")
    fun listDays(
        @PathVariable crewId: Long,
        @CurrentAccount accountId: Long,
        @RequestParam from: LocalDate,
        @RequestParam to: LocalDate
    ): ResponseEntity<ApiResponse<List<ReservationDayResponse>>> {
        val response = reservationBookingService.listReservationDays(accountId, crewId, from, to)
            .map { ReservationDayResponse.from(it) }
        return ResponseEntity.ok(ApiResponse.success(200, "Reservation days found", response))
    }

    @GetMapping("/days/availability")
    fun listDayAvailability(
        @PathVariable crewId: Long,
        @CurrentAccount accountId: Long,
        @RequestParam from: LocalDate,
        @RequestParam to: LocalDate
    ): ResponseEntity<ApiResponse<List<ReservationDayAvailabilityResponse>>> {
        val response = reservationBookingService.listDayAvailability(accountId, crewId, from, to)
            .map { ReservationDayAvailabilityResponse(it.date, it.bookable, it.opensAt, it.unavailableReason, it.bookingMode) }
        return ResponseEntity.ok(ApiResponse.success(200, "Reservation day availability found", response))
    }

    @PostMapping("/days/prepare")
    fun prepareDays(
        @PathVariable crewId: Long,
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: ReservationDaysPrepareRequest
    ): ResponseEntity<ApiResponse<List<ReservationDayResponse>>> {
        val response = reservationBookingService.prepareReservationDays(
            accountId,
            crewId,
            request.from,
            request.to
        ).map { ReservationDayResponse.from(it) }
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(ApiResponse.success(201, "Reservation days prepared", response))
    }

    @GetMapping("/days/{reservationDate}")
    fun getDay(
        @PathVariable crewId: Long,
        @PathVariable reservationDate: LocalDate,
        @CurrentAccount accountId: Long
    ): ResponseEntity<ApiResponse<ReservationDayResponse>> {
        val response = ReservationDayResponse.from(
            reservationBookingService.getReservationDay(accountId, crewId, reservationDate)
        )
        return ResponseEntity.ok(ApiResponse.success(200, "Reservation day found", response))
    }

    private fun reserveOneDate(crewId: Long, accountId: Long, guestId: Long?, date: LocalDate, stayPolicyVersion: Int?): ReservationResultResponse {
        return try {
            val result = if (guestId == null) {
                reservationBookingService.reserveMember(accountId, crewId, date, stayPolicyVersion)
            } else {
                reservationBookingService.reserveGuest(accountId, crewId, date, guestId, stayPolicyVersion)
            }
            ReservationResultResponse.from(date, result)
        } catch (ex: RuntimeException) {
            ReservationResultResponse.failed(date, ex.message)
        }
    }

    data class ReservationCreateRequest(
        @field:NotEmpty
        @field:Size(max = 62)
        val dates: List<@NotNull LocalDate> = emptyList(),
        val guestId: Long? = null,
        val stayPolicyVersion: Int? = null,
        /** 이번만 동의: share my phone number with the house managers for these stays. */
        val phoneSharingConsent: Boolean = false
    )

    data class ReservationDaysPrepareRequest(
        @field:NotNull
        val from: LocalDate,

        @field:NotNull
        val to: LocalDate
    )

    data class UpdateReservationManagementRequest(
        val paymentStatus: PaymentStatus? = null,
        @field:Size(max = 1000)
        val managerMemo: String? = null,
        val expectedManagerMemo: String? = null
    )

    data class ReservationManagementResponse(
        val reservationId: Long?,
        val reservationCode: String?,
        val paymentStatus: PaymentStatus?,
        val managerMemo: String?
    ) {
        companion object {
            fun from(booking: ReservationBooking, paymentStatus: PaymentStatus? = null): ReservationManagementResponse {
                return ReservationManagementResponse(
                    booking.id,
                    booking.publicCode,
                    paymentStatus,
                    booking.managerMemo
                )
            }
        }
    }

    data class ReservationCreateResponse(
        val crewId: Long,
        val accountId: Long,
        val results: List<ReservationResultResponse>
    )

    data class ReservationResultResponse(
        val date: LocalDate?,
        val reservationId: Long?,
        val reservationCode: String?,
        val status: ReservationStatus?,
        val waitlistPosition: Int?,
        val attempts: Int,
        val success: Boolean,
        val message: String?,
        val verificationRequired: Boolean = false
    ) {
        companion object {
            fun from(date: LocalDate?, result: ReservationBookingResult): ReservationResultResponse {
                return ReservationResultResponse(
                    date = date,
                    reservationId = result.reservationId,
                    reservationCode = result.reservationCode,
                    status = result.status,
                    waitlistPosition = result.waitlistPosition,
                    attempts = result.attempts,
                    success = true,
                    message = null
                )
            }

            fun failed(date: LocalDate, message: String?, verificationRequired: Boolean = false): ReservationResultResponse {
                return ReservationResultResponse(
                    date = date,
                    reservationId = null,
                    reservationCode = null,
                    status = null,
                    waitlistPosition = null,
                    attempts = 0,
                    success = false,
                    message = message,
                    verificationRequired = verificationRequired
                )
            }
        }
    }

    data class CrewDaySummaryResponse(
        val crewId: Long,
        val crewName: String,
        val shortName: String,
        val badgeColor: String,
        val guaranteedCapacity: Int,
        val confirmedCount: Int,
        val waitingCount: Int
    ) {
        companion object {
            fun from(s: ReservationDayView.CrewDaySummary) = CrewDaySummaryResponse(
                crewId = s.crewId,
                crewName = s.crewName,
                shortName = s.shortName,
                badgeColor = s.badgeColor,
                guaranteedCapacity = s.guaranteedCapacity,
                confirmedCount = s.confirmedCount,
                waitingCount = s.waitingCount
            )
        }
    }

    data class ReservationDayResponse(
        val reservationDayId: Long?,
        val crewId: Long?,
        val seasonHouseId: Long? = null,
        val seasonHouseName: String? = null,
        val shared: Boolean = false,
        val reservationDate: LocalDate,
        val capacityLimited: Boolean?,
        val capacity: Int?,
        val confirmedCount: Long,
        val waitingCount: Long,
        val canManageReservations: Boolean,
        val crewSummaries: List<CrewDaySummaryResponse> = emptyList(),
        val reservations: List<ReservationBookingResponse>,
        val bookable: Boolean,
        val cancellable: Boolean? = null,
        val opensAt: java.time.LocalDateTime?,
        val unavailableReason: String?,
        val bookingMode: String? = null
    ) {
        companion object {
            fun from(view: ReservationDayView): ReservationDayResponse {
                return ReservationDayResponse(
                    reservationDayId = view.reservationDayId,
                    crewId = view.crewId,
                    seasonHouseId = view.seasonHouseId,
                    seasonHouseName = view.seasonHouseName,
                    shared = view.shared,
                    reservationDate = view.reservationDate,
                    capacityLimited = view.capacityLimited,
                    capacity = view.capacity,
                    confirmedCount = view.confirmedCount,
                    waitingCount = view.waitingCount,
                    canManageReservations = view.canManageReservations,
                    crewSummaries = view.crewSummaries.map { CrewDaySummaryResponse.from(it) },
                    reservations = view.reservations.map { ReservationBookingResponse.from(it) },
                    bookable = view.bookable, cancellable = view.cancellable, opensAt = view.opensAt, unavailableReason = view.unavailableReason,
                    bookingMode = view.bookingMode
                )
            }
        }
    }

    data class ReservationDayAvailabilityResponse(
        val date: LocalDate,
        val bookable: Boolean,
        val opensAt: java.time.LocalDateTime?,
        val unavailableReason: String?,
        val bookingMode: String? = null
    )

    data class ReservationBookingResponse(
        val reservationId: Long?,
        val reservationCode: String?,
        val participantAccountId: Long?,
        val guestId: Long?,
        val requestedByAccountId: Long?,
        val crewId: Long? = null,
        val crewName: String? = null,
        val crewShortName: String? = null,
        val crewColor: String? = null,
        val status: ReservationStatus,
        val waitlistPosition: Int?,
        val waitlistReason: com.boardbuddy.boardbuddyserver.reservation.domain.WaitlistReason? = null,
        val quotaOverridden: Boolean = false,
        val lateApplication: Boolean = false,
        val paymentStatus: PaymentStatus?,
        val managerMemo: String?,
        val memberRole: String? = null,
        val teachingRequested: Boolean = false,
        val participantName: String? = null,
        val participantGender: com.boardbuddy.boardbuddyserver.account.domain.ProfileGender? = null,
        val stayCompleted: Boolean = false,
        val settlementStatus: com.boardbuddy.boardbuddyserver.reservation.domain.StayChargeStatus? = null,
        val settlementUpdatedAt: java.time.LocalDateTime? = null,
        val settlementAmountKrw: Int? = null,
        val settlementDepositorName: String? = null,
        val settlementNote: String? = null,
        val participantPhoneNumber: String? = null
    ) {
        companion object {
            fun from(view: ReservationDayView.ReservationBookingView): ReservationBookingResponse {
                return ReservationBookingResponse(
                    reservationId = view.reservationId,
                    reservationCode = view.reservationCode,
                    participantAccountId = view.participantAccountId,
                    guestId = view.guestId,
                    requestedByAccountId = view.requestedByAccountId,
                    crewId = view.crewId,
                    crewName = view.crewName,
                    crewShortName = view.crewShortName,
                    crewColor = view.crewColor,
                    status = view.status,
                    waitlistPosition = view.waitlistPosition,
                    waitlistReason = view.waitlistReason,
                    quotaOverridden = view.quotaOverridden,
                    lateApplication = view.lateApplication,
                    paymentStatus = view.paymentStatus,
                    managerMemo = view.managerMemo,
                    memberRole = view.memberRole,
                    teachingRequested = view.teachingRequested,
                    participantName = view.participantName,
                    participantGender = view.participantGender,
                    stayCompleted = view.stayCompleted,
                    settlementStatus = view.settlementStatus,
                    settlementUpdatedAt = view.settlementUpdatedAt,
                    settlementAmountKrw = view.settlementAmountKrw,
                    settlementDepositorName = view.settlementDepositorName,
                    settlementNote = view.settlementNote,
                    participantPhoneNumber = view.participantPhoneNumber
                )
            }
        }
    }
}
