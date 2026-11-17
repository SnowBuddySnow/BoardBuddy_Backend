package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.SchoolEmailVerificationService
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/accounts/onboarding/school-email-verifications")
class SignupSchoolEmailController(private val service: SchoolEmailVerificationService) {
    @PostMapping
    @ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
    fun start(@CurrentAccount accountId: Long, @Valid @RequestBody request: Start) =
        ApiResponse.success(202, "Signup school email sent", service.startSignup(accountId, request.schoolId, request.email))
    @PostMapping("/{challengeId}/confirm")
    fun confirm(@CurrentAccount accountId: Long, @PathVariable challengeId: String, @Valid @RequestBody request: Confirm) =
        ApiResponse.success(200, "Signup email confirmed", service.confirmSignup(accountId, challengeId, request.code))
    @GetMapping("/{challengeId}")
    fun status(@CurrentAccount accountId: Long, @PathVariable challengeId: String) =
        ApiResponse.success(200, "Signup email status", service.signupProofStatus(accountId, challengeId))
    data class Start(@field:Positive val schoolId: Long, @field:NotBlank @field:Email @field:Size(max = 150) val email: String)
    data class Confirm(@field:Pattern(regexp = "[0-9]{6}") val code: String)
}
