package com.boardbuddy.boardbuddyserver.notification.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.notification.application.InstallationSecretMismatchException
import com.boardbuddy.boardbuddyserver.notification.application.PushTokenInUseException
import com.boardbuddy.boardbuddyserver.notification.application.NotificationDeviceService
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationDevice
import jakarta.validation.Valid
import jakarta.validation.constraints.NotNull
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

/**
 * Native app push registration. The app calls PUT after sign-in and DELETE before sign-out. The first
 * PUT for an installation returns `installationSecret`; the app sends it back in
 * `X-Installation-Secret` on every later PUT for that installation.
 */
@RestController
class NotificationDeviceController(private val service: NotificationDeviceService) {

    @PutMapping("/api/notifications/devices/{installationId}")
    fun register(
        @CurrentAccount accountId: Long,
        @PathVariable installationId: String,
        @RequestHeader(INSTALLATION_SECRET_HEADER, required = false) installationSecret: String?,
        @Valid @RequestBody request: RegisterRequest
    ): ApiResponse<NotificationDeviceService.Device> = ApiResponse.success(
        200,
        "Notification device registered",
        service.register(
            accountId,
            NotificationDeviceService.RegisterCommand(
                installationId = installationId,
                platform = request.platform!!,
                provider = request.provider!!,
                pushToken = request.pushToken.orEmpty(),
                appVersion = request.appVersion,
                installationSecret = installationSecret
            )
        )
    )

    @DeleteMapping("/api/notifications/devices/{installationId}")
    fun unregister(
        @CurrentAccount accountId: Long,
        @PathVariable installationId: String
    ): ApiResponse<Void> {
        service.unregister(accountId, installationId)
        return ApiResponse.success(200, "Notification device unregistered")
    }

    @ExceptionHandler(InstallationSecretMismatchException::class)
    fun secretMismatch(ex: InstallationSecretMismatchException): ResponseEntity<ApiResponse<Map<String, String>>> =
        ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse(403, ex.message, mapOf("errorCode" to ex.code)))

    @ExceptionHandler(PushTokenInUseException::class)
    fun tokenInUse(ex: PushTokenInUseException): ResponseEntity<ApiResponse<Map<String, String>>> =
        ResponseEntity.status(HttpStatus.CONFLICT).body(ApiResponse(409, ex.message, mapOf("errorCode" to ex.code)))

    data class RegisterRequest(
        @field:NotNull val platform: NotificationDevice.Platform? = null,
        @field:NotNull val provider: NotificationDevice.Provider? = null,
        // Checked in the service, whose messages never echo the token back.
        val pushToken: String? = null,
        val appVersion: String? = null
    )

    companion object {
        const val INSTALLATION_SECRET_HEADER = "X-Installation-Secret"
    }
}
