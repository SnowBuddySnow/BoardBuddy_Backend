package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.application.SignupPolicyService
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDateTime

@RestController
@RequestMapping("/api/guests")
class GuestController(
    private val guestRepository: ReservationGuestRepository,
    private val phoneVerificationService: PhoneVerificationService,
    private val authProperties: FoundationAuthProperties,
    private val signupPolicyService: SignupPolicyService
) {

    @PostMapping("/phone-verifications")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun startPhoneVerification(
        @Valid @RequestBody request: GuestPhoneVerificationStartRequest
    ): ApiResponse<PhoneVerificationService.ChallengeStarted> {
        val started = phoneVerificationService.startGuestVerification(
            request.phoneNumber,
            request.guestInvitationId
        )
        return ApiResponse.success(202, "Guest phone verification started", started)
    }

    @PostMapping("/phone-verifications/{challengeId}/confirm")
    @Transactional
    fun confirmPhoneVerification(
        @PathVariable challengeId: String,
        @Valid @RequestBody request: GuestPhoneVerificationConfirmRequest
    ): ApiResponse<GuestResponse> {
        val verified = phoneVerificationService.confirmGuestVerification(challengeId, request.code)
        val guest = upsertVerifiedGuest(request.name.trim(), verified.normalizedPhoneNumber, verified.verifiedAt)
        return ApiResponse.success(200, "Guest phone verified", GuestResponse.from(guest))
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    fun register(@Valid @RequestBody request: GuestRequest): ApiResponse<GuestResponse> {
        val name = request.name.trim()
        val normalizedPhone = normalizeGuestPhone(request.phoneNumber)

        val verifiedAt = if (!request.challengeId.isNullOrBlank()) {
            val verified = phoneVerificationService.confirmGuestVerification(request.challengeId, request.verificationCode)
            require(verified.normalizedPhoneNumber == normalizedPhone) {
                "인증된 전화번호와 입력한 전화번호가 일치하지 않습니다."
            }
            verified.verifiedAt
        } else {
            val existing = guestRepository.findByNormalizedPhoneNumber(normalizedPhone).orElse(null)
            if (existing != null) {
                existing.name = name
                return ApiResponse.success(201, "Guest registered", GuestResponse.from(guestRepository.save(existing)))
            }
            if (authProperties.phoneVerification.isRequired) {
                throw IllegalStateException("게스트 등록을 위해 전화번호 OTP 인증이 필요합니다.")
            }
            LocalDateTime.now()
        }

        val guest = upsertVerifiedGuest(name, normalizedPhone, verifiedAt)
        return ApiResponse.success(201, "Guest registered", GuestResponse.from(guest))
    }

    private fun upsertVerifiedGuest(name: String, normalizedPhone: String, verifiedAt: LocalDateTime): ReservationGuest {
        val existing = guestRepository.findByNormalizedPhoneNumber(normalizedPhone).orElse(null)
        if (existing != null) {
            existing.name = name
            existing.phoneVerifiedAt = verifiedAt
            return guestRepository.save(existing)
        }
        signupPolicyService.requirePhoneAllowed(normalizedPhone)
        return guestRepository.save(
            ReservationGuest(
                name = name,
                normalizedPhoneNumber = normalizedPhone,
                phoneVerifiedAt = verifiedAt
            )
        )
    }

    private fun normalizeGuestPhone(raw: String): String {
        return try {
            PhoneVerificationService.normalizeKoreanMobile(raw)
        } catch (_: IllegalArgumentException) {
            raw.replace(Regex("[^0-9+]"), "")
        }
    }

    data class GuestPhoneVerificationStartRequest(
        @field:NotBlank @field:Pattern(regexp = "[0-9 +()-]{10,20}")
        val phoneNumber: String = "",
        val guestInvitationId: String? = null
    )

    data class GuestPhoneVerificationConfirmRequest(
        @field:NotBlank @field:Size(max = 50)
        val name: String = "",
        @field:NotBlank @field:Size(max = 12)
        val code: String = ""
    )

    data class GuestRequest(
        @field:NotBlank @field:Size(max = 50)
        val name: String = "",

        @field:NotBlank @field:Pattern(regexp = "[0-9 +()-]{10,20}")
        val phoneNumber: String = "",

        val challengeId: String? = null,
        val verificationCode: String? = null
    )

    data class GuestResponse(
        val id: Long?,
        val guestCode: String?,
        val name: String,
        val phoneNumber: String,
        val phoneVerifiedAt: LocalDateTime,
        val createdAt: LocalDateTime?
    ) {
        companion object {
            fun from(guest: ReservationGuest): GuestResponse {
                return GuestResponse(
                    guest.id,
                    guest.publicCode,
                    guest.name,
                    guest.normalizedPhoneNumber,
                    guest.phoneVerifiedAt,
                    guest.createdAt
                )
            }
        }
    }
}
