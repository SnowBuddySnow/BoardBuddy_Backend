package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.AccountProfileCommand
import com.boardbuddy.boardbuddyserver.account.application.AccountService
import com.boardbuddy.boardbuddyserver.account.application.SignupConsent
import com.boardbuddy.boardbuddyserver.account.domain.AccountConsentKind
import com.boardbuddy.boardbuddyserver.account.application.FoundationJwtService
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationResult
import com.boardbuddy.boardbuddyserver.account.application.PhoneVerificationService
import com.boardbuddy.boardbuddyserver.account.application.ProfileTypeConfirmationCommand
import com.boardbuddy.boardbuddyserver.account.application.SchoolEmailVerificationService
import com.boardbuddy.boardbuddyserver.account.domain.AccountProfile
import com.boardbuddy.boardbuddyserver.account.domain.AccountStatus
import com.boardbuddy.boardbuddyserver.account.domain.AccountType
import com.boardbuddy.boardbuddyserver.account.domain.ProfileGender
import com.boardbuddy.boardbuddyserver.account.domain.SocialLoginProvider
import com.boardbuddy.boardbuddyserver.account.domain.UniversityVerificationStatus
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationUnavailableException
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDateTime
import java.util.Optional

@RestController
@RequestMapping("/api/accounts")
class AccountController(
    private val accountService: AccountService,
    private val refreshTokenService: com.boardbuddy.boardbuddyserver.account.application.RefreshTokenService,
    private val jwtService: FoundationJwtService,
    private val phoneVerificationService: PhoneVerificationService,
    private val schoolEmailVerificationService: SchoolEmailVerificationService
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @PutMapping("/{accountId}/profile")
    fun completeProfile(
        @PathVariable accountId: Long,
        @CurrentAccount currentAccountId: Long,
        @Valid @RequestBody request: AccountProfileRequest
    ): ResponseEntity<ApiResponse<AccountProfileResponse>> {
        if (accountId != currentAccountId) {
            throw IllegalStateException("Cannot update another account profile")
        }
        val profile = accountService.completeProfile(
            accountId,
            AccountProfileCommand(
                request.userType,
                request.displayName,
                request.email,
                request.schoolId,
                request.studentNumber,
                request.gender,
                request.phoneNumber,
                request.schoolEmailChallengeId,
                request.nonMemberConversionToken,
                request.consents.orEmpty().map { SignupConsent(it.kind, it.version) }
            )
        )

        val schoolChallenge = if (profile.account.userType == AccountType.KUSBF && !profile.email.isNullOrBlank()) {
            tryStartSchoolEmailVerification(accountId)
        } else {
            Optional.empty()
        }
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Profile completed",
                AccountProfileResponse.from(
                    profile,
                    jwtService.generateAccessToken(accountId),
                    refreshTokenService.issue(accountId),
                    schoolChallenge.orElse(null)
                )
            )
        )
    }

    @PutMapping("/profile-type")
    fun confirmProfileType(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: ProfileTypeRequest
    ): ResponseEntity<ApiResponse<ProfileTypeResponse>> {
        val profile = accountService.confirmProfileType(
            accountId,
            ProfileTypeConfirmationCommand(
                request.userType,
                request.displayName,
                request.email,
                request.schoolId,
                request.studentNumber
            )
        )
        val schoolChallenge = if (profile.account.userType == AccountType.KUSBF && !profile.email.isNullOrBlank()) {
            tryStartSchoolEmailVerification(accountId)
        } else {
            Optional.empty()
        }
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Profile type confirmed",
                ProfileTypeResponse.from(profile, schoolChallenge.orElse(null))
            )
        )
    }

    @PostMapping("/phone-verifications")
    fun startPhoneVerification(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: StartPhoneVerificationRequest
    ): ResponseEntity<ApiResponse<PhoneChallengeResponse>> {
        val started = phoneVerificationService.start(accountId, request.phoneNumber)
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(
            ApiResponse.success(
                202,
                "Phone verification code requested",
                PhoneChallengeResponse(
                    started.challengeId,
                    started.expiresInSeconds,
                    started.retryAfterSeconds
                )
            )
        )
    }

    @PostMapping("/phone-verifications/{challengeId}/confirm")
    fun confirmPhoneVerification(
        @CurrentAccount accountId: Long,
        @PathVariable challengeId: String,
        @Valid @RequestBody request: ConfirmPhoneVerificationRequest
    ): ResponseEntity<ApiResponse<PhoneVerificationResponse>> {
        val result = phoneVerificationService.confirm(accountId, challengeId, request.code)
        return ResponseEntity.ok(
            ApiResponse.success(
                200,
                "Phone number verified",
                PhoneVerificationResponse.from(result)
            )
        )
    }

    @PostMapping("/school-email-verifications")
    fun startSchoolEmailVerification(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody(required = false) request: StartSchoolEmailVerificationRequest?
    ): ResponseEntity<ApiResponse<SchoolEmailChallengeResponse>> {
        val started = schoolEmailVerificationService.start(accountId, request?.email)
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(
            ApiResponse.success(
                202,
                "School verification email sent",
                SchoolEmailChallengeResponse.from(started)
            )
        )
    }

    @GetMapping("/school-email-verifications/status")
    fun schoolEmailVerificationStatus(
        @CurrentAccount accountId: Long
    ): ApiResponse<SchoolEmailVerificationStatusResponse> {
        return ApiResponse.success(
            200,
            "School email verification status",
            SchoolEmailVerificationStatusResponse.from(schoolEmailVerificationService.status(accountId))
        )
    }

    @PostMapping("/school-email-verifications/{challengeId}/confirm")
    fun confirmSchoolEmailVerification(
        @CurrentAccount accountId: Long,
        @PathVariable challengeId: String,
        @Valid @RequestBody request: ConfirmSchoolEmailVerificationRequest
    ): ApiResponse<SchoolEmailVerificationResponse> {
        return ApiResponse.success(
            200,
            "Student status verified",
            SchoolEmailVerificationResponse.from(
                schoolEmailVerificationService.confirmCode(accountId, challengeId, request.code)
            )
        )
    }

    @PostMapping("/school-email-verifications/activate")
    fun activateSchoolEmailVerification(
        @Valid @RequestBody request: ActivateSchoolEmailVerificationRequest
    ): ApiResponse<SchoolEmailVerificationResponse> {
        return ApiResponse.success(
            200,
            "Student status verified",
            SchoolEmailVerificationResponse.from(schoolEmailVerificationService.activate(request.token))
        )
    }

    private fun tryStartSchoolEmailVerification(accountId: Long): Optional<SchoolEmailVerificationService.ChallengeStarted> {
        return try {
            schoolEmailVerificationService.startIfConfigured(accountId)
        } catch (ex: SchoolEmailVerificationUnavailableException) {
            log.warn("Optional school email verification was not started for account {}: {}", accountId, ex.message)
            Optional.empty()
        } catch (ex: IllegalArgumentException) {
            log.warn("Optional school email verification was not started for account {}: {}", accountId, ex.message)
            Optional.empty()
        } catch (ex: IllegalStateException) {
            log.warn("Optional school email verification was not started for account {}: {}", accountId, ex.message)
            Optional.empty()
        }
    }

    data class AccountProfileRequest(
        val userType: AccountType?,
        @field:NotBlank @field:Size(max = 50) val displayName: String,
        @field:Email @field:Size(max = 150) val email: String?,
        val schoolId: Long?,
        @field:Size(max = 30) val studentNumber: String?,
        @field:NotNull val gender: ProfileGender,
        @field:NotBlank @field:Size(max = 20) val phoneNumber: String,
        @field:Size(max = 36) val schoolEmailChallengeId: String? = null,
        @field:Size(max = 64) val nonMemberConversionToken: String? = null,
        @field:Size(max = 10) val consents: List<@Valid ConsentRequest>? = null
    )

    data class ConsentRequest(
        val kind: AccountConsentKind,
        @field:Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}") val version: String? = null
    )

    data class ProfileTypeRequest(
        @field:NotNull val userType: AccountType,
        @field:Size(max = 50) val displayName: String?,
        @field:Email @field:Size(max = 150) val email: String?,
        val schoolId: Long?,
        @field:Size(max = 30) val studentNumber: String?
    )

    data class ProfileTypeResponse(
        val userType: AccountType,
        val displayName: String,
        val school: String?,
        val studentNumber: String?,
        val universityVerificationStatus: UniversityVerificationStatus,
        val schoolEmailVerification: SchoolEmailChallengeResponse?
    ) {
        companion object {
            fun from(
                profile: AccountProfile,
                schoolChallenge: SchoolEmailVerificationService.ChallengeStarted?
            ): ProfileTypeResponse {
                return ProfileTypeResponse(
                    profile.account.userType,
                    profile.displayName,
                    profile.school?.name,
                    profile.studentNumber,
                    if (schoolChallenge == null) profile.account.universityVerificationStatus else UniversityVerificationStatus.PENDING,
                    SchoolEmailChallengeResponse.fromNullable(schoolChallenge)
                )
            }
        }
    }

    data class StartPhoneVerificationRequest(
        @field:NotBlank @field:Size(max = 20) val phoneNumber: String
    )

    data class ConfirmPhoneVerificationRequest(
        @field:NotBlank @field:Pattern(regexp = "\\d{6}") val code: String
    )

    data class PhoneChallengeResponse(
        val challengeId: String,
        val expiresInSeconds: Long,
        val retryAfterSeconds: Int
    )

    data class PhoneVerificationResponse(
        val resolution: String,
        val accountId: Long?,
        val status: AccountStatus,
        val userType: AccountType,
        val accessToken: String,
        val refreshToken: String,
        val linkedProviders: List<SocialLoginProvider> = emptyList()
    ) {
        companion object {
            fun from(result: PhoneVerificationResult): PhoneVerificationResponse {
                return PhoneVerificationResponse(
                    result.resolution.name,
                    result.accountId,
                    result.status,
                    result.userType,
                    result.accessToken,
                    result.refreshToken,
                    result.linkedProviders
                )
            }
        }
    }

    data class AccountProfileResponse(
        val accountId: Long?,
        val accountCode: String,
        val userType: AccountType,
        val universityVerificationStatus: UniversityVerificationStatus,
        val displayName: String,
        val accessToken: String,
        val refreshToken: String,
        val schoolEmailVerification: SchoolEmailChallengeResponse?
    ) {
        companion object {
            fun from(
                profile: AccountProfile,
                accessToken: String,
                refreshToken: String,
                schoolChallenge: SchoolEmailVerificationService.ChallengeStarted?
            ): AccountProfileResponse {
                return AccountProfileResponse(
                    profile.accountId,
                    profile.account.publicCode ?: "",
                    profile.account.userType,
                    if (schoolChallenge == null) profile.account.universityVerificationStatus else UniversityVerificationStatus.PENDING,
                    profile.displayName,
                    accessToken,
                    refreshToken,
                    SchoolEmailChallengeResponse.fromNullable(schoolChallenge)
                )
            }
        }
    }

    data class ConfirmSchoolEmailVerificationRequest(
        @field:NotBlank @field:Pattern(regexp = "\\d{6}") val code: String
    )

    data class StartSchoolEmailVerificationRequest(
        @field:Email @field:Size(max = 150) val email: String?
    )

    data class ActivateSchoolEmailVerificationRequest(
        @field:NotBlank @field:Size(max = 100) val token: String
    )

    data class SchoolEmailChallengeResponse(
        val challengeId: String,
        val maskedEmail: String,
        val expiresInSeconds: Long,
        val retryAfterSeconds: Int,
        val expiresAt: LocalDateTime
    ) {
        companion object {
            fun from(started: SchoolEmailVerificationService.ChallengeStarted): SchoolEmailChallengeResponse {
                return SchoolEmailChallengeResponse(
                    started.challengeId,
                    started.maskedEmail,
                    started.expiresInSeconds,
                    started.retryAfterSeconds,
                    started.expiresAt
                )
            }

            fun fromNullable(started: SchoolEmailVerificationService.ChallengeStarted?): SchoolEmailChallengeResponse? {
                return started?.let { from(it) }
            }
        }
    }

    data class SchoolEmailVerificationResponse(
        val accountId: Long?,
        val schoolName: String,
        val maskedEmail: String,
        val status: UniversityVerificationStatus,
        val verifiedAt: LocalDateTime,
        val signupPending: Boolean = false
    ) {
        companion object {
            fun from(result: SchoolEmailVerificationService.VerificationResult): SchoolEmailVerificationResponse {
                return SchoolEmailVerificationResponse(
                    result.accountId,
                    result.schoolName,
                    result.maskedEmail,
                    result.status,
                    result.verifiedAt,
                    result.signupPending
                )
            }
        }
    }

    data class SchoolEmailVerificationStatusResponse(
        val status: UniversityVerificationStatus,
        val configured: Boolean,
        val deliveryAvailable: Boolean,
        val schoolName: String,
        val maskedEmail: String,
        val challengeId: String?,
        val expiresAt: LocalDateTime?,
        val retryAfterSeconds: Long = 0
    ) {
        companion object {
            fun from(status: SchoolEmailVerificationService.VerificationStatus): SchoolEmailVerificationStatusResponse {
                return SchoolEmailVerificationStatusResponse(
                    status.status,
                    status.configured,
                    status.deliveryAvailable,
                    status.schoolName,
                    status.maskedEmail,
                    status.challengeId,
                    status.expiresAt,
                    status.retryAfterSeconds
                )
            }
        }
    }
}
