package com.boardbuddy.boardbuddyserver.event.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.event.application.GroupizeService
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.*

@RestController
class GroupizeController(private val service: GroupizeService) {
    @GetMapping("/api/dashboard/events/{eventId}/groupize")
    fun state(@CurrentAccount accountId: Long, @PathVariable eventId: Long) =
        ApiResponse.success(200, "Groupize", service.state(accountId, eventId))

    @PutMapping("/api/dashboard/events/{eventId}/groupize/configuration")
    fun configure(@CurrentAccount accountId: Long, @PathVariable eventId: Long,
                  @Valid @RequestBody request: Configuration) =
        ApiResponse.success(200, "Groupize configured", service.configure(accountId, eventId, request.maximumApplicants, request.revisionToken))

    @PostMapping("/api/dashboard/events/{eventId}/groupize/children")
    fun children(@CurrentAccount accountId: Long, @PathVariable eventId: Long, @Valid @RequestBody request: Children) =
        ApiResponse.success(201, "Subevents created", service.createChildren(accountId, eventId,
            request.revisionToken, request.children.map { GroupizeService.ChildCommand(it.title, it.capacity, it.capacityLimited) }))

    @PostMapping("/api/dashboard/events/{eventId}/groupize/preview")
    fun preview(@CurrentAccount accountId: Long, @PathVariable eventId: Long, @Valid @RequestBody request: Preview) =
        ApiResponse.success(200, "Allocation preview", service.preview(accountId, eventId, request.revisionToken,
            request.placements, request.randomize, request.seed))

    @PutMapping("/api/dashboard/events/{eventId}/groupize/assignments")
    fun apply(@CurrentAccount accountId: Long, @PathVariable eventId: Long, @Valid @RequestBody request: Allocation) =
        ApiResponse.success(200, "Allocation applied", service.apply(accountId, eventId, request.revisionToken, request.placements))

    @GetMapping("/api/events/{eventId}/family")
    fun family(@CurrentAccount accountId: Long, @PathVariable eventId: Long) =
        ApiResponse.success(200, "Event family", service.family(accountId, eventId))

    data class Configuration(@field:NotBlank val revisionToken: String, @field:Positive val maximumApplicants: Int? = null)
    data class Child(@field:Size(max = 100) val title: String? = null,
                     @field:Positive val capacity: Int? = null, val capacityLimited: Boolean? = null)
    data class Children(@field:NotBlank val revisionToken: String,
                        @field:Valid @field:Size(min = 1, max = 50) val children: List<Child>)
    data class Preview(@field:NotBlank val revisionToken: String,
                       @field:Size(max = 5000) val placements: List<GroupizeService.Placement> = emptyList(),
                       val randomize: Boolean = false, val seed: Long? = null)
    data class Allocation(@field:NotBlank val revisionToken: String,
                          @field:Size(max = 5000) val placements: List<GroupizeService.Placement>)
}
