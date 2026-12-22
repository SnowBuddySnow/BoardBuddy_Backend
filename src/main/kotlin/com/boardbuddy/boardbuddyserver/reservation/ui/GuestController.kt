package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.application.InvalidPhoneVerificationCodeException
import com.boardbuddy.boardbuddyserver.account.application.SignupPolicyService
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.infrastructure.FoundationAuthProperties
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.exception.ForbiddenException
import com.boardbuddy.boardbuddyserver.common.exception.ResourceNotFoundException
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.domain.CrewMembershipStatus
import com.boardbuddy.boardbuddyserver.crew.infrastructure.CrewMembershipRepository
import com.boardbuddy.boardbuddyserver.featureflag.FeatureFlags
import com.boardbuddy.boardbuddyserver.featureflag.ReleaseFlags
import com.boardbuddy.boardbuddyserver.reservation.domain.ReservationGuest
import com.boardbuddy.boardbuddyserver.reservation.infrastructure.ReservationGuestRepository
import jakarta.validation.Validator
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

/**
 * Legacy member-side guest registration, used only by the member proxy booking flow.
 * When season-guest-self-booking is on, guests verify themselves through an invitation link,
 * so this API is closed. While it stays open it is limited to active crew members, never
 * renames an existing guest and charges SMS against the caller's own daily budget.
 */
@RestController
@RequestMapping("/api/guests")
class GuestController(
    private val guestRepository: ReservationGuestRepository,
    private val phoneVerificationService: PhoneVerificationService,
    private val authProperties: FoundationAuthProperties,
    private val signupPolicyService: SignupPolicyService,
    private val flags: FeatureFlags,
    private val memberships: CrewMembershipRepository,
    private val validator: Validator
) {

    private fun requireLegacyAccess(accountId: Long) {
        if (flags.isEnabled(ReleaseFlags.SEASON_GUEST_SELF_BOOKING)) throw ResourceNotFoundException("사용할 수 없는 기능이에요.")
        if (!memberships.existsByAccountIdAndStatus(accountId, CrewMembershipStatus.ACTIVE)) {
            throw ForbiddenException("크루 멤버만 게스트를 등록할 수 있어요.")
        }
    }

    /** Validates the body only after access is decided, so a closed endpoint reveals nothing about its input. */
    private fun <T : Any> valid(request: T): T {
        if (validator.validate(request).isNotEmpty()) throw IllegalArgumentException("입력한 정보를 다시 확인해 주세요.")
        return request
    }

    @PostMapping("/phone-verifications")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun startPhoneVerification(
        @CurrentAccount accountId: Long,
        @RequestBody body: GuestPhoneVerificationStartRequest
    ): ApiResponse<PhoneVerificationService.ChallengeStarted> {
        requireLegacyAccess(accountId)
        val request = valid(body)
        // Invitation-bound challenges are issued only by the invitation flow.
        val started = phoneVerificationService.startGuestVerification(
            request.phoneNumber,
            guestInvitationId = null,
            requestedAccountId = accountId
        )
        return ApiResponse.success(202, "Guest phone verification started", started)
    }

    @PostMapping("/phone-verifications/{challengeId}/confirm")
    @Transactional(noRollbackFor = [InvalidPhoneVerificationCodeException::class])
    fun confirmPhoneVerification(
        @CurrentAccount accountId: Long,
        @PathVariable challengeId: String,
        @RequestBody body: GuestPhoneVerificationConfirmRequest
    ): ApiResponse<GuestResponse> {
        requireLegacyAccess(accountId)
        val request = valid(body)
        val verified = phoneVerificationService.confirmGuestVerification(challengeId, request.code, requestedAccountId = accountId)
        val guest = upsertVerifiedGuest(request.name.trim(), verified.normalizedPhoneNumber, verified.verifiedAt)
        return ApiResponse.success(200, "Guest phone verified", GuestResponse.from(guest))
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional(noRollbackFor = [InvalidPhoneVerificationCodeException::class])
    fun register(
        @CurrentAccount accountId: Long,
        @RequestBody body: GuestRequest
    ): ApiResponse<GuestResponse> {
        requireLegacyAccess(accountId)
        val request = valid(body)
        val name = request.name.trim()
        val normalizedPhone = normalizeGuestPhone(request.phoneNumber)

        val verifiedAt = if (!request.challengeId.isNullOrBlank()) {
            val verified = phoneVerificationService.confirmGuestVerification(
                request.challengeId, request.verificationCode, requestedAccountId = accountId
            )
            require(verified.normalizedPhoneNumber == normalizedPhone) {
                "인증된 전화번호와 입력한 전화번호가 일치하지 않습니다."
            }
            verified.verifiedAt
        } else {
            // Without a fresh OTP the caller must not learn whether a number is registered or rename
            // its guest, so an unverified request is rejected whenever verification is required.
            if (authProperties.phoneVerification.isRequired) {
                throw IllegalStateException("게스트 등록을 위해 전화번호 인증이 필요해요.")
            }
            guestRepository.findByNormalizedPhoneNumber(normalizedPhone).orElse(null)?.let {
                return ApiResponse.success(201, "Guest registered", GuestResponse.from(it))
            }
            LocalDateTime.now()
        }

        val guest = upsertVerifiedGuest(name, normalizedPhone, verifiedAt)
        return ApiResponse.success(201, "Guest registered", GuestResponse.from(guest))
    }

    private fun upsertVerifiedGuest(name: String, normalizedPhone: String, verifiedAt: LocalDateTime): ReservationGuest {
        val existing = guestRepository.findByNormalizedPhoneNumber(normalizedPhone).orElse(null)
        if (existing != null) {
            // The same number keeps its first name; a member cannot rename someone else's guest.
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
