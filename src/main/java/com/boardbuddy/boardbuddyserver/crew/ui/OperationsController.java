package com.boardbuddy.boardbuddyserver.crew.ui;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.crew.application.CrewPermissionService;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewEventManagerAssignment;
import com.boardbuddy.boardbuddyserver.crew.domain.OperationPermission;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/operations")
@RequiredArgsConstructor
public class OperationsController {

    private final AccountRepository accountRepository;
    private final CrewPermissionService crewPermissionService;

    @GetMapping("/context")
    public ResponseEntity<ApiResponse<OperationsContextResponse>> context(@CurrentAccount Long accountId) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new IllegalArgumentException("Account not found"));
        List<String> permissions = crewPermissionService.permissionsFor(account).stream()
                .map(Enum::name)
                .sorted()
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Operations context retrieved", new OperationsContextResponse(permissions)));
    }

    @PostMapping("/crews/{crewId}/event-managers")
    public ResponseEntity<ApiResponse<EventManagerAssignmentResponse>> grantEventManager(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @Valid @RequestBody EventManagerRequest request
    ) {
        CrewEventManagerAssignment assignment = crewPermissionService.grantEventManager(accountId, crewId, request.accountId());
        return ResponseEntity.ok(ApiResponse.success(200, "Event manager assigned", EventManagerAssignmentResponse.from(assignment)));
    }

    @GetMapping("/crews/{crewId}/members")
    public ResponseEntity<ApiResponse<List<CrewMemberAccessResponse>>> listCrewMembers(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId
    ) {
        List<CrewMemberAccessResponse> members = crewPermissionService.listCrewMemberAccess(accountId, crewId).stream()
                .map(member -> new CrewMemberAccessResponse(
                        member.accountId(), member.displayName(), member.crewRole().name(), member.eventManager()
                ))
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Crew access retrieved", members));
    }

    @DeleteMapping("/crews/{crewId}/event-managers/{targetAccountId}")
    public ResponseEntity<ApiResponse<Void>> revokeEventManager(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @PathVariable Long targetAccountId
    ) {
        crewPermissionService.revokeEventManager(accountId, crewId, targetAccountId);
        return ResponseEntity.ok(ApiResponse.success(200, "Event manager removed"));
    }

    public record EventManagerRequest(@NotNull Long accountId) { }

    public record CrewMemberAccessResponse(Long accountId, String displayName, String crewRole, boolean eventManager) { }

    public record EventManagerAssignmentResponse(Long crewId, Long accountId, Long grantedByAccountId) {
        static EventManagerAssignmentResponse from(CrewEventManagerAssignment assignment) {
            return new EventManagerAssignmentResponse(
                    assignment.getCrew().getId(), assignment.getAccount().getId(), assignment.getGrantedByAccount().getId()
            );
        }
    }

    public record OperationsContextResponse(List<String> permissions) {
        public boolean canOperate() {
            return !permissions.isEmpty();
        }
    }
}
