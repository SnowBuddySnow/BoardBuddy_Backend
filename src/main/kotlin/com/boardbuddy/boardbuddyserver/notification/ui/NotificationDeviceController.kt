package com.boardbuddy.boardbuddyserver.notification.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.notification.application.NotificationDeviceService
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationDevice
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** Native app push registration. The app calls PUT after sign-in and DELETE before sign-out. */
@RestController
class NotificationDeviceController(private val service: NotificationDeviceService) {

    @PutMapping("/api/notifications/devices/{installationId}")
    fun register(
        @CurrentAccount accountId: Long,
        @PathVariable installationId: String,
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
                pushToken = request.pushToken.trim(),
                appVersion = request.appVersion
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

    data class RegisterRequest(
        @field:NotNull val platform: NotificationDevice.Platform? = null,
        @field:NotNull val provider: NotificationDevice.Provider? = null,
        @field:NotBlank @field:Size(max = 255) val pushToken: String = "",
        @field:Size(max = 20) val appVersion: String? = null
    )
}
