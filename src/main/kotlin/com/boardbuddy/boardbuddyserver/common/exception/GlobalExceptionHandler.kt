package com.boardbuddy.boardbuddyserver.common.exception

import com.boardbuddy.boardbuddyserver.account.infrastructure.AppleSignInUnavailableException
import com.boardbuddy.boardbuddyserver.account.infrastructure.PhoneVerificationUnavailableException
import com.boardbuddy.boardbuddyserver.account.infrastructure.SchoolEmailVerificationUnavailableException
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.account.application.InvalidRefreshTokenException
import com.boardbuddy.boardbuddyserver.event.application.EventGuestVerificationRateLimitException
import com.boardbuddy.boardbuddyserver.event.application.GroupizeConflictException
import com.boardbuddy.boardbuddyserver.reservation.application.SeasonHouseConflictException
import jakarta.persistence.OptimisticLockException
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class GlobalExceptionHandler {
    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleUnreadableBody(): ResponseEntity<ApiResponse<Void>> =
        ResponseEntity.badRequest().body(ApiResponse.error(400, "Invalid request body"))

    @ExceptionHandler(com.boardbuddy.boardbuddyserver.crew.application.InvitationRateLimitException::class)
    fun invitationRateLimit(ex: com.boardbuddy.boardbuddyserver.crew.application.InvitationRateLimitException): ResponseEntity<ApiResponse<Void>> =
        ResponseEntity.status(429).header("Retry-After", ex.retryAfterSeconds.toString()).body(ApiResponse.error(429, ex.message))

    @ExceptionHandler(EventGuestVerificationRateLimitException::class)
    fun eventGuestVerificationRateLimit(ex: EventGuestVerificationRateLimitException): ResponseEntity<ApiResponse<Void>> =
        ResponseEntity.status(429).header("Retry-After", ex.retryAfterSeconds.toString()).body(ApiResponse.error(429, ex.message))

    @ExceptionHandler(InvalidRefreshTokenException::class)
    fun invalidRefresh(ex: InvalidRefreshTokenException): ResponseEntity<ApiResponse<Void>> =
        ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(ApiResponse.error(401, ex.message))

    @ExceptionHandler(GroupizeConflictException::class)
    fun handleGroupizeConflict(ex: GroupizeConflictException): ResponseEntity<ApiResponse<Void>> =
        ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse.error(409, ex.message))

    @ExceptionHandler(SeasonHouseConflictException::class)
    fun handleSeasonHouseConflict(ex: SeasonHouseConflictException): ResponseEntity<ApiResponse<Map<String, Any?>>> =
        ResponseEntity.status(HttpStatus.CONFLICT).body(
            ApiResponse(409, ex.message, mapOf("errorCode" to ex.code) + ex.details)
        )

    @ExceptionHandler(OptimisticLockingFailureException::class, OptimisticLockException::class)
    fun handleConcurrentUpdate(): ResponseEntity<ApiResponse<Void>> {
        // Never leak SQL, table names or entity values from persistence exceptions.
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .body(ApiResponse.error(409, "This resource was changed by another request. Reload it before saving again."))
    }

    @ExceptionHandler(
        PhoneVerificationUnavailableException::class,
        SchoolEmailVerificationUnavailableException::class,
        AppleSignInUnavailableException::class
    )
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
