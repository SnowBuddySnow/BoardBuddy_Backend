package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.common.application.ApplicationAdmissionService
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.domain.GuestApprovalMode
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationBookingService
import com.boardbuddy.boardbuddyserver.reservation.application.ReservationSchedule
import com.boardbuddy.boardbuddyserver.reservation.application.SeasonBookingAvailability
import com.boardbuddy.boardbuddyserver.reservation.application.SeasonGuestAccessService
import com.boardbuddy.boardbuddyserver.reservation.application.SeasonHouseService
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationBookingRepository
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

@RestController
class SeasonGuestBookingController(
    private val access: SeasonGuestAccessService,
    private val booking: ReservationBookingService,
    private val bookings: ReservationBookingRepository,
    private val houses: SeasonHouseService,
    private val admission: ApplicationAdmissionService,
    private val clock: Clock,
    private val availability: SeasonBookingAvailability
) {
    @PostMapping("/api/public/guest-invitations/preview")
    fun preview(@Valid @RequestBody request: Link) = ok(access.preview(request.token))

    @PostMapping("/api/public/season-guests/phone")
    fun phone(@Valid @RequestBody request: Phone): ResponseEntity<ApiResponse<com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService.ChallengeStarted>> {
        require(request.privacyConsent) { "개인정보 수집·이용에 동의해 주세요." }
        return ok(access.start(request.token, request.phoneNumber))
    }

    @PostMapping("/api/public/season-guests/phone/confirm")
    fun confirm(@Valid @RequestBody request: Confirm) = ok(access.confirm(request.token, request.challengeId, request.code, request.name,
        request.privacyConsent, request.privacyVersion ?: 1, request.thirdPartyConsent == true))

    @PostMapping("/api/public/season-guests/availability")
    @Transactional(readOnly = true)
    fun availability(@Valid @RequestBody request: Availability): ResponseEntity<ApiResponse<List<Day>>> {
        val invitation = access.session(request.bookingToken)
        val link = houses.requireActiveLinkForCrew(invitation.crew!!.id!!)
        val house = link.seasonHouse
        require(!request.from.isAfter(request.to) && ChronoUnit.DAYS.between(request.from, request.to) < 62) { "날짜 범위를 확인해 주세요." }
        val guestReview = link.guestApprovalMode == GuestApprovalMode.INVITE_WITH_MANAGER_APPROVAL
        // Only bookability is exposed: no roster or head counts reach the public guest page.
        return ok(availability.range(house, request.from, request.to, nowKst(), guestReview).map {
            Day(it.date, it.bookable, it.opensAt, it.unavailableReason, it.bookingMode)
        })
    }

    @PostMapping("/api/public/season-guests/admission")
    @Transactional
    fun admission(@Valid @RequestBody request: Admission): ResponseEntity<ApiResponse<ApplicationAdmissionService.View>> {
        val invitation = access.session(request.bookingToken)
        val house = houses.requireActiveLinkForCrew(invitation.crew!!.id!!).seasonHouse
        var opensAt: Long? = null
        if (request.action != ApplicationAdmissionService.Action.LEAVE) {
            val decision = ReservationSchedule.booking(house, request.date, nowKst(), availability.lateApplicationActive(house))
            if (decision.reason == "NOT_OPEN_YET" && decision.opensAt != null) opensAt = decision.opensAt.atZone(ZoneId.of("Asia/Seoul")).toInstant().toEpochMilli()
            else check(decision.bookable) {
                if (decision.reason == "SAME_DAY_BOOKING_CLOSED") "숙박 당일에는 추가 신청을 받지 않아요." else "예약 가능한 날짜를 선택해 주세요."
            }
        }
        return ok(admission.update(ApplicationAdmissionService.houseScope(house.id!!), principal(invitation.verifiedGuest!!.id!!), request.action, opensAt))
    }

    @PostMapping("/api/public/season-guests/reservations")
    fun reserve(@Valid @RequestBody request: Reserve,
        @RequestHeader(ApplicationAdmissionService.TICKET_HEADER, required = false) ticket: String?
    ): ResponseEntity<ApiResponse<List<ReservationApiController.ReservationResultResponse>>> {
        require(request.stayPolicyVersion == 1) { "숙박일 안내에 동의해 주세요." }
        val scope = access.scope(request.bookingToken)
        val house = houses.requireActiveLinkForCrew(scope.crewId).seasonHouse
        // One verified person keeps one place even if they receive multiple invitations.
        admission.requireTicket(ApplicationAdmissionService.houseScope(house.id!!), principal(scope.guestId), ticket)
        val results = request.dates.distinct().map { date ->
            try { ReservationApiController.ReservationResultResponse.from(date, booking.reserveSelfGuest(request.bookingToken, date, request.stayPolicyVersion)) }
            catch (ex: com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException) {
                ReservationApiController.ReservationResultResponse.failed(date, ex.message, verificationRequired = true)
            }
            catch (ex: com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException) {
                ReservationApiController.ReservationResultResponse.failed(date, ex.message, verificationRequired = true)
            }
            catch (ex: com.boardbuddy.boardbuddyserver.featureflag.FlagException) {
                ReservationApiController.ReservationResultResponse.failed(date, ex.message, verificationRequired = ex.status == 404)
            }
            catch (ex: RuntimeException) { ReservationApiController.ReservationResultResponse.failed(date, ex.message) }
        }
        return ok(results)
    }

    @PostMapping("/api/public/season-guests/reservations/lookup")
    @Transactional(readOnly = true)
    fun lookup(@Valid @RequestBody request: Session): ResponseEntity<ApiResponse<List<Receipt>>> {
        val invitation = access.session(request.bookingToken)
        return ok(bookings.findAllByGuestInvitationIdOrderByReservationDayReservationDateAsc(invitation.id).map {
            Receipt(it.reservationDay.reservationDate, it.publicCode, it.status.name, it.waitlistPosition)
        })
    }

    private fun nowKst() = LocalDateTime.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul"))
    private fun principal(id: Long) = "SEASON_GUEST:$id"
    private fun <T> ok(data: T) = ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(200, "Guest booking", data))
    data class Link(@field:NotBlank @field:Size(max = 43) val token: String = "")
    data class Phone(@field:NotBlank @field:Size(max = 43) val token: String = "", @field:NotBlank @field:Size(max = 20) val phoneNumber: String = "", val privacyConsent: Boolean = false)
    data class Confirm(@field:NotBlank @field:Size(max = 43) val token: String = "", @field:NotBlank val challengeId: String = "",
        @field:NotBlank @field:Size(max = 12) val code: String = "", @field:NotBlank @field:Size(max = 50) val name: String = "", val privacyConsent: Boolean = false,
        val privacyVersion: Int? = 1, val thirdPartyConsent: Boolean? = false)
    data class Session(@field:NotBlank @field:Size(max = 43) val bookingToken: String = "")
    data class Availability(@field:NotBlank @field:Size(max = 43) val bookingToken: String = "", val from: LocalDate, val to: LocalDate)
    data class Admission(@field:NotBlank @field:Size(max = 43) val bookingToken: String = "", val date: LocalDate,
        val action: ApplicationAdmissionService.Action = ApplicationAdmissionService.Action.JOIN)
    data class Reserve(@field:NotBlank @field:Size(max = 43) val bookingToken: String = "",
        @field:NotEmpty @field:Size(max = 62) val dates: List<LocalDate> = emptyList(), val stayPolicyVersion: Int? = null)
    data class Day(val date: LocalDate, val bookable: Boolean, val opensAt: LocalDateTime?, val unavailableReason: String?, val bookingMode: String? = null)
    data class Receipt(val date: LocalDate, val reservationCode: String?, val status: String, val waitlistPosition: Int?)
}
