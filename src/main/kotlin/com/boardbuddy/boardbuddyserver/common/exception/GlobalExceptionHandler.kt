package com.boardbuddy.boardbuddyserver.common.exception

import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationUnavailableException
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationUnavailableException
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class GlobalExceptionHandler {

    @ExceptionHandler(PhoneVerificationUnavailableException::class, SchoolEmailVerificationUnavailableException::class)
    fun handleVerificationUnavailable(ex: RuntimeException): ResponseEntity<ApiResponse<Void>> {
        return ResponseEntity.status(503).body(ApiResponse.error(503, ex.message))
    }

    @ExceptionHandler(JwtTokenExpiredException::class)
    fun handleExpiredJwt(ex: JwtTokenExpiredException): ResponseEntity<ApiResponse<Void>> {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
            .body(ApiResponse.error(401, "Expired JWT token"))
    }

    @ExceptionHandler(DuplicateReservationException::class)
    fun handleDuplicateReservation(ex: DuplicateReservationException): ResponseEntity<ApiResponse<Void>> {
        return ResponseEntity.badRequest()
            .body(ApiResponse.error(400, ex.message))
    }

    @ExceptionHandler(ForbiddenException::class)
    fun handleForbidden(ex: ForbiddenException): ResponseEntity<ApiResponse<Void>> {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
            .body(ApiResponse.error(403, ex.message))
    }

    @ExceptionHandler(ResourceNotFoundException::class)
    fun handleResourceNotFound(ex: ResourceNotFoundException): ResponseEntity<ApiResponse<Void>> {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
            .body(ApiResponse.error(404, ex.message))
    }

    @ExceptionHandler(
        IllegalArgumentException::class,
        IllegalStateException::class,
        MethodArgumentNotValidException::class
    )
    fun handleBadRequest(ex: Exception): ResponseEntity<ApiResponse<Void>> {
        return ResponseEntity.badRequest()
            .body(ApiResponse.error(400, ex.message))
    }
}
