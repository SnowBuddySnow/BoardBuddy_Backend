package com.boardbuddy.boardbuddyserver.reservation.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.reservation.application.*
import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.web.bind.annotation.*
import java.time.LocalDate

@RestController
@RequestMapping("/api/crews/{crewId}/season-stays")
class SeasonStayController(private val passes: SeasonPassService, private val announcements: StayAnnouncementService, private val management: SeasonPassManagementService) {
    @GetMapping("/passes")
    fun list(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @RequestParam(defaultValue = "") query: String,
        @RequestParam(defaultValue = "0") page: Int, @RequestParam(defaultValue = "30") size: Int) =
        ApiResponse.success(200, "Season pass members retrieved", management.list(accountId, crewId, query, page, size))

    @GetMapping("/passes/{memberId}/history")
    fun history(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @PathVariable memberId: Long,
        @RequestParam(defaultValue = "0") page: Int, @RequestParam(defaultValue = "10") size: Int) =
        ApiResponse.success(200, "Stay history retrieved", management.history(accountId, crewId, memberId, page, size))

    @PutMapping("/passes")
    fun assign(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @Valid @RequestBody request: AssignmentRequest) =
        ApiResponse.success(200, "Season passes assigned", mapOf("updated" to management.assign(accountId, crewId, request.memberIds,
            SeasonPassService.PassCommand(request.name, request.startsOn, request.endsOn, request.totalNights, request.passType))))
    // Distinct routes make an older Backend reject PAYG writes instead of interpreting null as an unlimited pass.
    @PutMapping("/passes/payg")
    fun assignPayg(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @Valid @RequestBody request: AssignmentRequest): ApiResponse<Map<String, Int>> {
        require(request.totalNights == null) { "방문형 이용권에는 선불 박수를 설정할 수 없습니다." }
        return ApiResponse.success(200, "PAYG passes assigned", mapOf("updated" to management.assign(accountId, crewId, request.memberIds,
            SeasonPassService.PassCommand(request.name, request.startsOn, request.endsOn, null, com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType.PAYG))))
    }

    @PutMapping("/passes/{memberId}/payg")
    fun updatePayg(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @PathVariable memberId: Long,
        @Valid @RequestBody request: PassRequest): ApiResponse<SeasonPassService.Summary> {
        require(request.totalNights == null) { "방문형 이용권에는 선불 박수를 설정할 수 없습니다." }
        return ApiResponse.success(200, "PAYG pass updated", passes.update(accountId, crewId, memberId,
            SeasonPassService.PassCommand(request.name, request.startsOn, request.endsOn, null, com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType.PAYG)))
    }

    @GetMapping("/pass")
    fun mine(@CurrentAccount accountId: Long, @PathVariable crewId: Long) =
        ApiResponse.success(200, "Season pass retrieved", passes.summary(accountId, crewId, accountId))

    @GetMapping("/passes/{memberId}")
    fun memberPass(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @PathVariable memberId: Long) =
        ApiResponse.success(200, "Season pass retrieved", passes.summary(accountId, crewId, memberId))

    @PutMapping("/passes/{memberId}")
    fun updatePass(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @PathVariable memberId: Long,
        @Valid @RequestBody request: PassRequest) = ApiResponse.success(200, "Season pass updated",
        passes.update(accountId, crewId, memberId, SeasonPassService.PassCommand(request.name, request.startsOn, request.endsOn, request.totalNights, request.passType)))

    @PatchMapping("/reservations/{reservationId}/completion")
    fun complete(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @PathVariable reservationId: Long, @RequestBody request: CompletionRequest): ApiResponse<Void> {
        passes.complete(accountId, crewId, reservationId, request.completed)
        return ApiResponse.success(200, "Stay completion updated")
    }

    @GetMapping("/announcements")
    fun notices(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @RequestParam date: LocalDate) =
        ApiResponse.success(200, "Stay announcements retrieved", announcements.list(accountId, crewId, date))

    @PostMapping("/announcements")
    fun send(@CurrentAccount accountId: Long, @PathVariable crewId: Long, @Valid @RequestBody request: AnnouncementRequest) =
        ApiResponse.success(201, "Stay announcement sent", announcements.send(accountId, crewId, request.date, request.title, request.body, request.scope))

    data class PassRequest(@field:NotBlank @field:Size(max = 60) val name: String, val startsOn: LocalDate? = null, val endsOn: LocalDate? = null, @field:Min(1) @field:Max(366) val totalNights: Int?, val passType: com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType? = null)
    data class AssignmentRequest(@field:NotEmpty @field:Size(max = 50) val memberIds: List<Long>,
        @field:NotBlank @field:Size(max = 60) val name: String, val startsOn: LocalDate? = null, val endsOn: LocalDate? = null,
        @field:Min(1) @field:Max(366) val totalNights: Int?, val passType: com.boardbuddy.boardbuddyserver.reservation.domain.SeasonPassType? = null)
    data class CompletionRequest(val completed: Boolean)
    data class AnnouncementRequest(val date: LocalDate, val requestKey: String? = null,
        val scope: StayAnnouncementService.Scope = StayAnnouncementService.Scope.HOUSE,
        @field:NotBlank @field:Size(max = 120) val title: String, @field:NotBlank @field:Size(max = 1000) val body: String)
}
