package com.boardbuddy.boardbuddyserver.account.ui

import com.boardbuddy.boardbuddyserver.account.application.SignupAuditService
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/admin/signup-audits")
class SignupAuditController(private val signupAuditService: SignupAuditService) {

    @PostMapping
    fun create(
        @CurrentAccount developerAccountId: Long
    ): ResponseEntity<ApiResponse<SignupAuditService.SignupAuditAccount>> {
        return ResponseEntity.status(HttpStatus.CREATED).body(
            ApiResponse.success(
                201,
                "Disposable signup audit account created",
                signupAuditService.create(developerAccountId)
            )
        )
    }

    @DeleteMapping("/{auditAccountId}")
    fun delete(
        @CurrentAccount developerAccountId: Long,
        @PathVariable auditAccountId: Long
    ): ResponseEntity<ApiResponse<Void>> {
        signupAuditService.delete(developerAccountId, auditAccountId)
        return ResponseEntity.ok(ApiResponse.success(200, "Signup audit account deleted", null))
    }
}
