package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.infrastructure.VerifiedPhoneIdentityRepository
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import org.springframework.http.ResponseEntity
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class OnboardingController(private val phones: VerifiedPhoneIdentityRepository) {
    @GetMapping("/api/accounts/onboarding")
    @Transactional(readOnly = true)
    fun status(@CurrentAccount accountId: Long): ResponseEntity<ApiResponse<Status>> {
        val phone = phones.findByAccountId(accountId).orElse(null)?.normalizedPhoneNumber
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(ApiResponse.success(200, "Your onboarding status", Status(phone)))
    }
    data class Status(val verifiedPhoneNumber: String?)
}
