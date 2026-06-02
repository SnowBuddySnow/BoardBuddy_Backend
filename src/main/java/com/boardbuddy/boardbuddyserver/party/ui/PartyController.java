package com.boardbuddy.boardbuddyserver.party.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.party.application.CreatePartyEventCommand;
import com.boardbuddy.boardbuddyserver.party.application.PartyContactView;
import com.boardbuddy.boardbuddyserver.party.application.PartyService;
import com.boardbuddy.boardbuddyserver.party.application.UpdatePartyPolicyCommand;
import com.boardbuddy.boardbuddyserver.party.domain.AttendanceRecord;
import com.boardbuddy.boardbuddyserver.party.domain.AttendanceStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyContactType;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEvent;
import com.boardbuddy.boardbuddyserver.party.domain.PartyEventStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyGlobalPolicy;
import com.boardbuddy.boardbuddyserver.party.domain.PartyGroup;
import com.boardbuddy.boardbuddyserver.party.domain.PartyGroupStatus;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMember;
import com.boardbuddy.boardbuddyserver.party.domain.PartyMemberStatus;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

@RestController
@RequestMapping("/api/party-events")
@RequiredArgsConstructor
public class PartyController {

    private final PartyService partyService;

    @GetMapping("/policy")
    public ResponseEntity<ApiResponse<PartyPolicyResponse>> getPolicy() {
        return ResponseEntity.ok(ApiResponse.success(200, "Party policy found",
                PartyPolicyResponse.from(partyService.getPolicy())));
    }

    @PutMapping("/policy")
    public ResponseEntity<ApiResponse<PartyPolicyResponse>> updatePolicy(
            @CurrentAccount Long accountId,
            @Valid @RequestBody PartyPolicyUpdateRequest request
    ) {
        PartyGlobalPolicy policy = partyService.updatePolicy(accountId, request.toCommand());
        return ResponseEntity.ok(ApiResponse.success(200, "Party policy updated", PartyPolicyResponse.from(policy)));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<PartyEventResponse>> createEvent(
            @CurrentAccount Long accountId,
            @Valid @RequestBody PartyEventCreateRequest request
    ) {
        PartyEvent event = partyService.createEvent(accountId, request.toCommand());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Party event created", PartyEventResponse.from(event, false)));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<PartyEventResponse>>> listOpenEvents() {
        List<PartyEventResponse> response = partyService.listOpenEvents().stream()
                .map(event -> PartyEventResponse.from(event, false))
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Party events found", response));
    }

    @GetMapping("/{eventId}")
    public ResponseEntity<ApiResponse<PartyEventResponse>> getEvent(@PathVariable Long eventId) {
        PartyEvent event = partyService.getEvent(eventId);
        return ResponseEntity.ok(ApiResponse.success(200, "Party event found", PartyEventResponse.from(event, false)));
    }

    @PostMapping("/{eventId}/open")
    public ResponseEntity<ApiResponse<PartyEventResponse>> openEvent(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        PartyEvent event = partyService.openEvent(accountId, eventId);
        return ResponseEntity.ok(ApiResponse.success(200, "Party event opened", PartyEventResponse.from(event, false)));
    }

    @PostMapping("/{eventId}/cancel")
    public ResponseEntity<ApiResponse<PartyEventResponse>> cancelEvent(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        PartyEvent event = partyService.cancelEvent(accountId, eventId);
        return ResponseEntity.ok(ApiResponse.success(200, "Party event canceled", PartyEventResponse.from(event, false)));
    }

    @PostMapping("/{eventId}/complete")
    public ResponseEntity<ApiResponse<PartyEventResponse>> completeEvent(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        PartyEvent event = partyService.completeEvent(accountId, eventId);
        return ResponseEntity.ok(ApiResponse.success(200, "Party event completed", PartyEventResponse.from(event, false)));
    }

    @PostMapping("/{eventId}/join")
    public ResponseEntity<ApiResponse<PartyMemberResponse>> joinEvent(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        PartyMember member = partyService.joinEvent(accountId, eventId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "Party event joined", PartyMemberResponse.from(member)));
    }

    @DeleteMapping("/{eventId}/me")
    public ResponseEntity<ApiResponse<PartyMemberResponse>> leaveEvent(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        PartyMember member = partyService.leaveEvent(accountId, eventId);
        return ResponseEntity.ok(ApiResponse.success(200, "Party event left", PartyMemberResponse.from(member)));
    }

    @GetMapping("/{eventId}/contact")
    public ResponseEntity<ApiResponse<PartyContactResponse>> getContact(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId
    ) {
        PartyContactView contact = partyService.getContact(accountId, eventId);
        return ResponseEntity.ok(ApiResponse.success(200, "Party contact found", PartyContactResponse.from(contact)));
    }

    @PostMapping("/{eventId}/members/{targetAccountId}/attendance")
    public ResponseEntity<ApiResponse<AttendanceResponse>> markAttendance(
            @CurrentAccount Long accountId,
            @PathVariable Long eventId,
            @PathVariable Long targetAccountId,
            @Valid @RequestBody AttendanceMarkRequest request
    ) {
        AttendanceRecord record = partyService.markAttendance(
                accountId,
                eventId,
                targetAccountId,
                request.status(),
                request.note()
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Party attendance marked", AttendanceResponse.from(record)));
    }

    public record PartyEventCreateRequest(
            @NotBlank @Size(max = 100) String title,
            String description,
            @NotNull LocalDateTime startsAt,
            @NotBlank @Size(max = 200) String locationName,
            @Min(1) @Max(100) Integer groupCapacity,
            PartyContactType contactType,
            @Size(max = 500) String contactValue,
            @Size(max = 500) String contactNote
    ) {
        CreatePartyEventCommand toCommand() {
            return new CreatePartyEventCommand(
                    title,
                    description,
                    startsAt,
                    locationName,
                    groupCapacity,
                    contactType,
                    contactValue,
                    contactNote
            );
        }
    }

    public record PartyPolicyUpdateRequest(
            @NotNull @Min(1) @Max(100) Integer defaultGroupCapacity,
            @NotNull @Min(1) @Max(100) Integer maxGroupCapacity,
            @NotNull @Min(1) @Max(100) Integer maxMembersPerSchoolPerGroup,
            @NotNull @Min(1) @Max(100) Integer maxJoinsPerDay,
            @NotNull @Min(1) @Max(1000) Integer maxJoinsPerSeason,
            @NotNull @Min(1) @Max(365) Integer noShowRestrictionDays,
            @NotNull @Min(0) @Max(168) Integer lateCancelCutoffHours
    ) {
        UpdatePartyPolicyCommand toCommand() {
            return new UpdatePartyPolicyCommand(
                    defaultGroupCapacity,
                    maxGroupCapacity,
                    maxMembersPerSchoolPerGroup,
                    maxJoinsPerDay,
                    maxJoinsPerSeason,
                    noShowRestrictionDays,
                    lateCancelCutoffHours
            );
        }
    }

    public record AttendanceMarkRequest(
            @NotNull AttendanceStatus status,
            @Size(max = 500) String note
    ) {
    }

    public record PartyEventResponse(
            Long eventId,
            Long managerAccountId,
            String title,
            String description,
            LocalDateTime startsAt,
            String locationName,
            PartyEventStatus status,
            Integer groupCapacity,
            Integer maxMembersPerSchoolPerGroup,
            Integer maxJoinsPerDay,
            Integer maxJoinsPerSeason,
            long joinedCount,
            List<PartyGroupResponse> groups,
            boolean contactAvailable
    ) {
        static PartyEventResponse from(PartyEvent event, boolean contactAvailable) {
            return new PartyEventResponse(
                    event.getId(),
                    event.getCreatedByManager().getId(),
                    event.getTitle(),
                    event.getDescription(),
                    event.getStartsAt(),
                    event.getLocationName(),
                    event.getStatus(),
                    event.getGroupCapacity(),
                    event.getMaxMembersPerSchoolPerGroup(),
                    event.getMaxJoinsPerDay(),
                    event.getMaxJoinsPerSeason(),
                    event.joinedCount(),
                    event.getGroups().stream()
                            .sorted(Comparator.comparing(PartyGroup::getGroupNumber))
                            .map(PartyGroupResponse::from)
                            .toList(),
                    contactAvailable
            );
        }
    }

    public record PartyGroupResponse(
            Long groupId,
            Integer groupNumber,
            Integer capacity,
            PartyGroupStatus status,
            long joinedCount
    ) {
        static PartyGroupResponse from(PartyGroup group) {
            return new PartyGroupResponse(
                    group.getId(),
                    group.getGroupNumber(),
                    group.getCapacity(),
                    group.getStatus(),
                    group.joinedCount()
            );
        }
    }

    public record PartyMemberResponse(
            Long partyMemberId,
            Long eventId,
            Long groupId,
            Long accountId,
            Long schoolId,
            PartyMemberStatus status,
            LocalDateTime joinedAt
    ) {
        static PartyMemberResponse from(PartyMember member) {
            return new PartyMemberResponse(
                    member.getId(),
                    member.getEvent().getId(),
                    member.getGroup().getId(),
                    member.getAccount().getId(),
                    member.getSchool().getId(),
                    member.getStatus(),
                    member.getJoinedAt()
            );
        }
    }

    public record PartyContactResponse(
            PartyContactType type,
            String value,
            String note
    ) {
        static PartyContactResponse from(PartyContactView contact) {
            return new PartyContactResponse(contact.type(), contact.value(), contact.note());
        }
    }

    public record PartyPolicyResponse(
            Integer defaultGroupCapacity,
            Integer maxGroupCapacity,
            Integer maxMembersPerSchoolPerGroup,
            Integer maxJoinsPerDay,
            Integer maxJoinsPerSeason,
            Integer noShowRestrictionDays,
            Integer lateCancelCutoffHours
    ) {
        static PartyPolicyResponse from(PartyGlobalPolicy policy) {
            return new PartyPolicyResponse(
                    policy.getDefaultGroupCapacity(),
                    policy.getMaxGroupCapacity(),
                    policy.getMaxMembersPerSchoolPerGroup(),
                    policy.getMaxJoinsPerDay(),
                    policy.getMaxJoinsPerSeason(),
                    policy.getNoShowRestrictionDays(),
                    policy.getLateCancelCutoffHours()
            );
        }
    }

    public record AttendanceResponse(
            Long attendanceRecordId,
            Long eventId,
            Long groupId,
            Long accountId,
            AttendanceStatus status,
            LocalDateTime markedAt,
            String note
    ) {
        static AttendanceResponse from(AttendanceRecord record) {
            return new AttendanceResponse(
                    record.getId(),
                    record.getEvent().getId(),
                    record.getGroup().getId(),
                    record.getAccount().getId(),
                    record.getStatus(),
                    record.getMarkedAt(),
                    record.getNote()
            );
        }
    }
}
