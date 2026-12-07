package com.boardbuddy.boardbuddyserver.crew.ui

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse
import com.boardbuddy.boardbuddyserver.crew.application.CrewService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

@RestController
@RequestMapping("/api/crews")
class CrewController(
    private val crewService: CrewService
) {

    @GetMapping("/{crewId}")
    fun get(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long
    ): ApiResponse<CrewService.CrewView> {
        return ApiResponse.success(200, "Crew", crewService.getCrew(accountId, crewId))
    }

    @GetMapping("/{crewId}/members")
    fun members(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long
    ): ApiResponse<List<CrewService.MemberView>> {
        return ApiResponse.success(200, "Crew members", crewService.listMembers(accountId, crewId, false))
    }

    @GetMapping("/{crewId}/managers")
    fun managers(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long
    ): ApiResponse<List<CrewService.MemberView>> {
        return ApiResponse.success(200, "Crew managers", crewService.listMembers(accountId, crewId, true))
    }

    @GetMapping("/{crewId}/applications")
    fun applications(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long
    ): ApiResponse<List<CrewService.ApplicationView>> {
        return ApiResponse.success(200, "Crew applications", crewService.listApplications(accountId, crewId))
    }

    @GetMapping("/my-applications")
    fun myApplications(@CurrentAccount accountId: Long): ApiResponse<List<CrewService.MyApplicationView>> {
        return ApiResponse.success(200, "Current crew applications", crewService.listMyApplications(accountId))
    }

    @GetMapping("/discover")
    fun discover(
        @CurrentAccount accountId: Long,
        @RequestParam(defaultValue = "") query: String
    ): ApiResponse<List<CrewService.CrewDiscoveryView>> {
        return ApiResponse.success(200, "Discoverable crews", crewService.discoverCrews(accountId, query))
    }

    @PostMapping("/{crewId}/applications")
    @ResponseStatus(HttpStatus.CREATED)
    fun apply(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: ApplyRequest
    ): ApiResponse<CrewService.JoinResult> {
        val result = crewService.apply(accountId, crewId)
        val message = if (result.status == CrewService.JoinStatus.JOINED) "Crew joined" else "Crew application created"
        return ApiResponse.success(201, message, result)
    }

    @DeleteMapping("/my-applications/{applicationId}")
    fun withdraw(
        @CurrentAccount accountId: Long,
        @PathVariable applicationId: Long
    ): ApiResponse<Void> {
        crewService.withdrawApplication(accountId, applicationId)
        return ApiResponse.success(200, "Crew application withdrawn", null)
    }

    @DeleteMapping("/{crewId}/membership")
    fun leaveCrew(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long
    ): ApiResponse<Void> {
        crewService.leaveCrew(accountId, crewId)
        return ApiResponse.success(200, "Crew membership ended", null)
    }

    @PostMapping("/{crewId}/applications/{applicationId}/approve")
    fun process(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @PathVariable applicationId: Long,
        @RequestBody request: DecisionRequest
    ): ApiResponse<Void> {
        crewService.processApplication(accountId, crewId, applicationId, request.decision == 1)
        return ApiResponse.success(200, "Crew application processed", null)
    }

    @PatchMapping("/{crewId}/info")
    fun update(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @Valid @RequestBody request: UpdateCrewRequest
    ): ApiResponse<Void> {
        crewService.update(accountId, crewId, request.toCommand())
        return ApiResponse.success(200, "Crew updated", null)
    }

    @PostMapping("/{crewId}/pin/reset")
    fun resetPin(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long
    ): ApiResponse<PinResponse> {
        return ApiResponse.success(200, "Crew PIN reset", PinResponse(crewService.resetPin(accountId, crewId)))
    }

    @PostMapping("/{crewId}/managers/{targetAccountId}")
    fun promote(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @PathVariable targetAccountId: Long
    ): ApiResponse<Void> {
        crewService.promote(accountId, crewId, targetAccountId)
        return ApiResponse.success(200, "Crew manager promoted", null)
    }

    @DeleteMapping("/{crewId}/managers/{targetAccountId}")
    fun demote(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @PathVariable targetAccountId: Long
    ): ApiResponse<Void> {
        crewService.demote(accountId, crewId, targetAccountId)
        return ApiResponse.success(200, "Crew manager demoted", null)
    }

    @GetMapping("/{crewId}/usage-statistics")
    fun usage(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long
    ): ApiResponse<List<CrewService.UsageView>> {
        return ApiResponse.success(200, "Crew usage statistics", crewService.usage(accountId, crewId))
    }

    @GetMapping("/{crewId}/calendar")
    fun calendar(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @RequestParam date: LocalDate,
        @RequestParam(defaultValue = "false") showMySchedule: Boolean
    ): ApiResponse<CrewService.CalendarView> {
        return ApiResponse.success(
            200,
            "Crew calendar",
            crewService.calendar(accountId, crewId, date, showMySchedule)
        )
    }

    @GetMapping("/{crewId}/calendar/my")
    fun myCalendar(
        @CurrentAccount accountId: Long,
        @PathVariable crewId: Long,
        @RequestParam date: LocalDate
    ): ApiResponse<CrewService.MyCalendarView> {
        return ApiResponse.success(200, "Current crew calendar", crewService.myCalendar(accountId, crewId, date))
    }

    data class ApplyRequest(
        /** Ignored: joining by crew search no longer needs a PIN. Kept so older clients still parse. */
        val crewPIN: String? = null
    )

    data class DecisionRequest(
        val decision: Int
    )

    data class PinResponse(
        val crewPin: String
    )

    data class UpdateCrewRequest(
        val name: String? = null,
        val crewName: String? = null,
        val reservationOpenDay: DayOfWeek? = null,
        val reservationOpenTime: LocalTime? = null,
        val reservationOpenOffsetDays: Int? = null,
        val reservationPeriodLimitDays: Int? = null,
        val dailyCapacity: Int? = null,
        val isCapacityLimited: Boolean? = null,
        val schoolVerificationRequired: Boolean? = null,
        val verifiedSchoolAutoJoinEnabled: Boolean? = null,
        val seasonHouseGuestEnabled: Boolean? = null,
        val teachingEnabled: Boolean? = null,
        val reservationWindowDays: Int? = null,
        val reservationAlwaysOpen: Boolean? = null,
        val inviteLinkAutoJoinEnabled: Boolean? = null
    ) {
        fun toCommand(): CrewService.UpdateCrewCommand {
            return CrewService.UpdateCrewCommand(
                name = name,
                crewName = crewName,
                reservationOpenDay = reservationOpenDay,
                reservationOpenTime = reservationOpenTime,
                reservationOpenOffsetDays = reservationOpenOffsetDays,
                reservationPeriodLimitDays = reservationPeriodLimitDays,
                dailyCapacity = dailyCapacity,
                capacityLimited = isCapacityLimited,
                schoolVerificationRequired = schoolVerificationRequired,
                verifiedSchoolAutoJoinEnabled = verifiedSchoolAutoJoinEnabled,
                seasonHouseGuestEnabled = seasonHouseGuestEnabled,
                teachingEnabled = teachingEnabled,
                reservationWindowDays = reservationWindowDays,
                reservationAlwaysOpen = reservationAlwaysOpen,
                inviteLinkAutoJoinEnabled = inviteLinkAutoJoinEnabled
            )
        }
    }
}
