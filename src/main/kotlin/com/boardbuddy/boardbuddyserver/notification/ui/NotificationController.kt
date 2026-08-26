package com.boardbuddy.boardbuddyserver.notification.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.notification.application.NotificationService
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationAudienceType
import com.boardbuddy.boardbuddyserver.notification.domain.NotificationChannel
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDateTime

@RestController
class NotificationController(
    private val service: NotificationService
) {

    @GetMapping("/api/notifications")
    fun feed(
        @CurrentAccount accountId: Long,
        @RequestParam(defaultValue = "30") limit: Int
    ): ApiResponse<NotificationService.Feed> {
        return ApiResponse.success(200, "Notifications retrieved", service.feed(accountId, limit))
    }

    @PatchMapping("/api/notifications/{id}/read")
    fun read(
        @CurrentAccount accountId: Long,
        @PathVariable id: Long
    ): ApiResponse<Void> {
        service.markRead(accountId, id)
        return ApiResponse.success(200, "Notification marked as read")
    }

    @PostMapping("/api/admin/notifications")
    @ResponseStatus(HttpStatus.CREATED)
    fun global(
        @CurrentAccount accountId: Long,
        @Valid @RequestBody request: CreateRequest
    ): ApiResponse<NotificationService.Item> {
        return ApiResponse.success(201, "Global notification created", service.createGlobal(accountId, request.command()))
    }

    @PostMapping("/api/crews/{crewId}/notifications")
    @ResponseStatus(HttpStatus.CREATED)
    fun manager(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: ManagerCreateRequest
    ): ApiResponse<List<NotificationService.Item>> {
        return ApiResponse.success(
            201,
            "Crew notification created",
            service.createManager(
                accountId,
                crewId,
                NotificationService.ManagerCreateCommand(
                    request.audienceType,
                    request.accountIds,
                    request.message.command()
                )
            )
        )
    }

    data class CreateRequest(
        @field:NotBlank @field:Size(max = 60)
        val type: String = "",

        @field:NotBlank @field:Size(max = 120)
        val title: String = "",

        @field:NotBlank @field:Size(max = 1000)
        val body: String = "",

        @field:Size(max = 500)
        val actionUrl: String? = null,

        val channels: Set<NotificationChannel>? = null,
        val publishedAt: LocalDateTime? = null,
        val expiresAt: LocalDateTime? = null
    ) {
        fun command(): NotificationService.CreateCommand {
            return NotificationService.CreateCommand(type, title, body, actionUrl, channels, publishedAt, expiresAt)
        }
    }

    data class ManagerCreateRequest(
        @field:NotNull
        val audienceType: NotificationAudienceType,

        val accountIds: List<Long>? = null,

        @field:NotNull @field:Valid
        val message: CreateRequest
    )
}
