package com.boardbuddy.boardbuddyserver.crew.ui;

import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.crew.application.CrewAdminService;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

@RestController
@RequestMapping("/api/admin/crews")
@RequiredArgsConstructor
public class CrewAdminController {

    private final CrewAdminService crewAdminService;

    @GetMapping
    public ResponseEntity<ApiResponse<AdminCrewDataResponse>> getAdminData(@CurrentAccount Long accountId) {
        CrewAdminService.AdminCrewData data = crewAdminService.getAdminData(accountId);
        return ResponseEntity.ok(ApiResponse.success(200, "Crew administration data retrieved",
                new AdminCrewDataResponse(
                        data.crews().stream().map(CrewResponse::from).toList(),
                        data.schools().stream().map(SchoolResponse::from).toList()
                )));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<CrewResponse>> createCrew(
            @CurrentAccount Long accountId,
            @Valid @RequestBody CreateCrewRequest request
    ) {
        CoreCrew crew = crewAdminService.create(accountId, request.toCommand());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Crew created", CrewResponse.from(crew)));
    }

    @PostMapping("/schools")
    public ResponseEntity<ApiResponse<SchoolResponse>> createSchool(
            @CurrentAccount Long accountId,
            @Valid @RequestBody CreateSchoolRequest request
    ) {
        School school = crewAdminService.createSchool(accountId, new CrewAdminService.CreateSchoolCommand(request.name()));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "School created", SchoolResponse.from(school)));
    }

    public record CreateCrewRequest(
            @NotBlank @Size(max = 50) String name,
            Long schoolId,
            @NotBlank @Pattern(regexp = "\\d{4}", message = "PIN must contain exactly four digits") String pin,
            @Min(1) @Max(10000) int dailyCapacity,
            boolean capacityLimited,
            @Min(0) @Max(365) int reservationPeriodLimitDays,
            DayOfWeek reservationOpenDay,
            LocalTime reservationOpenTime,
            @Min(0) @Max(365) Integer reservationOpenOffsetDays,
            @Size(max = 500) String profileImageUrl
    ) {
        CrewAdminService.CreateCrewCommand toCommand() {
            return new CrewAdminService.CreateCrewCommand(
                    name, schoolId, pin, dailyCapacity, capacityLimited, reservationPeriodLimitDays,
                    reservationOpenDay, reservationOpenTime, reservationOpenOffsetDays,
                    profileImageUrl
            );
        }
    }

    public record CreateSchoolRequest(@NotBlank @Size(max = 100) String name) { }

    public record AdminCrewDataResponse(List<CrewResponse> crews, List<SchoolResponse> schools) { }

    public record SchoolResponse(Long id, String name) {
        static SchoolResponse from(School school) {
            return new SchoolResponse(school.getId(), school.getName());
        }
    }

    public record CrewResponse(
            Long id,
            String name,
            Long schoolId,
            String schoolName,
            CrewStatus status,
            int dailyCapacity,
            boolean capacityLimited,
            int reservationPeriodLimitDays,
            DayOfWeek reservationOpenDay,
            LocalTime reservationOpenTime,
            Integer reservationOpenOffsetDays,
            String profileImageUrl,
            LocalDateTime createdAt
    ) {
        static CrewResponse from(CoreCrew crew) {
            School school = crew.getAffiliatedSchool();
            return new CrewResponse(
                    crew.getId(), crew.getName(), school == null ? null : school.getId(),
                    school == null ? null : school.getName(), crew.getStatus(), crew.getDailyCapacity(),
                    Boolean.TRUE.equals(crew.getCapacityLimited()), crew.getReservationPeriodLimitDays(),
                    crew.getReservationOpenDay(), crew.getReservationOpenTime(),
                    crew.getReservationOpenOffsetDays(), crew.getProfileImageUrl(), crew.getCreatedAt()
            );
        }
    }
}
