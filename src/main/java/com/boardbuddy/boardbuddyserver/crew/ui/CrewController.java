package com.boardbuddy.boardbuddyserver.crew.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.crew.application.CrewService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.LocalDate;
import java.util.List;
import org.springframework.web.bind.annotation.RequestParam;

@RestController
@RequestMapping("/api/crews")
@RequiredArgsConstructor
public class CrewController {

    private final CrewService crewService;

    @GetMapping("/{crewId}")
    public ApiResponse<CrewService.CrewView> get(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId
    ) {
        return ApiResponse.success(200, "Crew", crewService.getCrew(accountId, crewId));
    }

    @GetMapping("/{crewId}/members")
    public ApiResponse<List<CrewService.MemberView>> members(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId
    ) {
        return ApiResponse.success(200, "Crew members", crewService.listMembers(accountId, crewId, false));
    }

    @GetMapping("/{crewId}/managers")
    public ApiResponse<List<CrewService.MemberView>> managers(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId
    ) {
        return ApiResponse.success(200, "Crew managers", crewService.listMembers(accountId, crewId, true));
    }

    @GetMapping("/{crewId}/applications")
    public ApiResponse<List<CrewService.ApplicationView>> applications(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId
    ) {
        return ApiResponse.success(200, "Crew applications", crewService.listApplications(accountId, crewId));
    }

    @GetMapping("/my-applications")
    public ApiResponse<List<CrewService.MyApplicationView>> myApplications(@CurrentAccount Long accountId) {
        return ApiResponse.success(200, "Current crew applications", crewService.listMyApplications(accountId));
    }

    @GetMapping("/discover")
    public ApiResponse<List<CrewService.CrewDiscoveryView>> discover(
            @CurrentAccount Long accountId,
            @RequestParam(defaultValue = "") String query
    ) {
        return ApiResponse.success(200, "Discoverable crews", crewService.discoverCrews(accountId, query));
    }

    @PostMapping("/{crewId}/applications")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<Void> apply(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @Valid @RequestBody ApplyRequest request
    ) {
        crewService.apply(accountId, crewId, request.crewPIN());
        return ApiResponse.success(201, "Crew application created", null);
    }

    @DeleteMapping("/my-applications/{applicationId}")
    public ApiResponse<Void> withdraw(
            @CurrentAccount Long accountId,
            @PathVariable Long applicationId
    ) {
        crewService.withdrawApplication(accountId, applicationId);
        return ApiResponse.success(200, "Crew application withdrawn", null);
    }

    @PostMapping("/{crewId}/applications/{applicationId}/approve")
    public ApiResponse<Void> process(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @PathVariable Long applicationId,
            @RequestBody DecisionRequest request
    ) {
        crewService.processApplication(accountId, crewId, applicationId, request.decision() == 1);
        return ApiResponse.success(200, "Crew application processed", null);
    }

    @PatchMapping("/{crewId}/info")
    public ApiResponse<Void> update(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @Valid @RequestBody UpdateCrewRequest request
    ) {
        crewService.update(accountId, crewId, request.toCommand());
        return ApiResponse.success(200, "Crew updated", null);
    }

    @PostMapping("/{crewId}/pin/reset")
    public ApiResponse<PinResponse> resetPin(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId
    ) {
        return ApiResponse.success(200, "Crew PIN reset", new PinResponse(crewService.resetPin(accountId, crewId)));
    }

    @PostMapping("/{crewId}/managers/{targetAccountId}")
    public ApiResponse<Void> promote(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @PathVariable Long targetAccountId
    ) {
        crewService.promote(accountId, crewId, targetAccountId);
        return ApiResponse.success(200, "Crew manager promoted", null);
    }

    @DeleteMapping("/{crewId}/managers/{targetAccountId}")
    public ApiResponse<Void> demote(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @PathVariable Long targetAccountId
    ) {
        crewService.demote(accountId, crewId, targetAccountId);
        return ApiResponse.success(200, "Crew manager demoted", null);
    }

    @GetMapping("/{crewId}/usage-statistics")
    public ApiResponse<List<CrewService.UsageView>> usage(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId
    ) {
        return ApiResponse.success(200, "Crew usage statistics", crewService.usage(accountId, crewId));
    }

    @GetMapping("/{crewId}/calendar")
    public ApiResponse<CrewService.CalendarView> calendar(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @RequestParam LocalDate date,
            @RequestParam(defaultValue = "false") boolean showMySchedule
    ) {
        return ApiResponse.success(
                200,
                "Crew calendar",
                crewService.calendar(accountId, crewId, date, showMySchedule)
        );
    }

    @GetMapping("/{crewId}/calendar/my")
    public ApiResponse<CrewService.MyCalendarView> myCalendar(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @RequestParam LocalDate date
    ) {
        return ApiResponse.success(200, "Current crew calendar", crewService.myCalendar(accountId, crewId, date));
    }

    public record ApplyRequest(@NotBlank String crewPIN) { }
    public record DecisionRequest(int decision) { }
    public record PinResponse(String crewPin) { }

    public record UpdateCrewRequest(
            String name,
            String crewName,
            DayOfWeek reservationOpenDay,
            LocalTime reservationOpenTime,
            Integer reservationOpenOffsetDays,
            Integer reservationPeriodLimitDays,
            Integer dailyCapacity,
            Boolean isCapacityLimited,
            Boolean schoolVerificationRequired
    ) {
        CrewService.UpdateCrewCommand toCommand() {
            return new CrewService.UpdateCrewCommand(
                    name,
                    crewName,
                    reservationOpenDay,
                    reservationOpenTime,
                    reservationOpenOffsetDays,
                    reservationPeriodLimitDays,
                    dailyCapacity,
                    isCapacityLimited,
                    schoolVerificationRequired
            );
        }
    }
}
