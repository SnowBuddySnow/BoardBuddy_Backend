package com.boardbuddy.boardbuddyserver.crew.ui;

import com.boardbuddy.boardbuddyserver.account.domain.School;
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.crew.application.CrewAdminService;
import com.boardbuddy.boardbuddyserver.crew.domain.CoreCrew;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewApprovalStatus;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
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
                        data.schools().stream().map(SchoolResponse::from).toList(),
                        data.developerAccess()
                )));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<CrewResponse>> createCrew(
            @CurrentAccount Long accountId,
            @Valid @RequestBody CreateCrewRequest request
    ) {
        CoreCrew crew = crewAdminService.create(accountId, request.toCommand());
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(ApiResponse.success(202, "Crew creation requested", CrewResponse.from(crew)));
    }

    @PostMapping("/{crewId}/approval")
    public ResponseEntity<ApiResponse<CrewResponse>> reviewCrew(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @Valid @RequestBody ReviewCrewRequest request
    ) {
        CoreCrew crew = crewAdminService.review(accountId, crewId, request.toCommand());
        return ResponseEntity.ok(ApiResponse.success(200, "Crew creation request reviewed", CrewResponse.from(crew)));
    }

    @PutMapping("/{crewId}/school-affiliation")
    public ResponseEntity<ApiResponse<CrewResponse>> affiliateSchool(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @Valid @RequestBody SchoolAffiliationRequest request
    ) {
        CoreCrew crew = crewAdminService.affiliateSchool(accountId, crewId, request.schoolId());
        return ResponseEntity.ok(ApiResponse.success(200, "Crew school affiliation updated", CrewResponse.from(crew)));
    }

    public record CreateCrewRequest(
            @NotBlank @Size(max = 50) String name,
            @NotBlank @Pattern(regexp = "\\d{4}", message = "PIN must contain exactly four digits") String pin,
            DayOfWeek reservationOpenDay,
            LocalTime reservationOpenTime,
            @Min(0) @Max(365) Integer reservationOpenOffsetDays,
            @Size(max = 500) String profileImageUrl
    ) {
        CrewAdminService.CreateCrewCommand toCommand() {
            return new CrewAdminService.CreateCrewCommand(
                    name, pin,
                    reservationOpenDay, reservationOpenTime, reservationOpenOffsetDays,
                    profileImageUrl
            );
        }
    }

    public record ReviewCrewRequest(
            @NotNull CrewAdminService.CrewApprovalDecision decision,
            @Size(max = 500) String note
    ) {
        CrewAdminService.ReviewCrewCommand toCommand() {
            return new CrewAdminService.ReviewCrewCommand(decision, note);
        }
    }

    public record SchoolAffiliationRequest(@NotNull Long schoolId) { }

    public record AdminCrewDataResponse(
            List<CrewResponse> crews,
            List<SchoolResponse> schools,
            boolean developerAccess
    ) { }

    public record SchoolResponse(Long id, String schoolCode, String name) {
        static SchoolResponse from(School school) {
            return new SchoolResponse(school.getId(), school.getPublicCode(), school.getName());
        }
    }

    public record CrewResponse(
            Long id,
            String crewCode,
            String name,
            Long schoolId,
            String schoolName,
            CrewStatus status,
            CrewApprovalStatus approvalStatus,
            Long requestedByAccountId,
            Long reviewedByAccountId,
            LocalDateTime reviewedAt,
            String approvalNote,
            boolean seasonHouseActive,
            boolean kusbfAssociated,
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
                    crew.getId(), crew.getPublicCode(), crew.getName(), school == null ? null : school.getId(),
                    school == null ? null : school.getName(), crew.getStatus(), crew.getApprovalStatus(),
                    crew.getRequestedBy() == null ? null : crew.getRequestedBy().getId(),
                    crew.getReviewedBy() == null ? null : crew.getReviewedBy().getId(),
                    crew.getReviewedAt(), crew.getApprovalNote(),
                    crew.isSeasonHouseActive(), crew.isKusbfAssociated(),
                    crew.getDailyCapacity(),
                    Boolean.TRUE.equals(crew.getCapacityLimited()), crew.getReservationPeriodLimitDays(),
                    crew.getReservationOpenDay(), crew.getReservationOpenTime(),
                    crew.getReservationOpenOffsetDays(), crew.getProfileImageUrl(), crew.getCreatedAt()
            );
        }
    }
}
