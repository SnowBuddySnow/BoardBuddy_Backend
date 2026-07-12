package com.boardbuddy.boardbuddyserver.crew.ui;

import com.boardbuddy.boardbuddyserver.account.domain.Account;
import com.boardbuddy.boardbuddyserver.account.infrastructure.AccountRepository;
import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.crew.application.CrewPermissionService;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewPartyManagerAssignment;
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

    @PostMapping("/crews/{crewId}/party-managers")
    public ResponseEntity<ApiResponse<PartyManagerAssignmentResponse>> grantPartyManager(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @Valid @RequestBody PartyManagerRequest request
    ) {
        CrewPartyManagerAssignment assignment = crewPermissionService.grantPartyManager(accountId, crewId, request.accountId());
        return ResponseEntity.ok(ApiResponse.success(200, "Party manager assigned", PartyManagerAssignmentResponse.from(assignment)));
    }

    @GetMapping("/crews/{crewId}/members")
    public ResponseEntity<ApiResponse<List<CrewMemberAccessResponse>>> listCrewMembers(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId
    ) {
        List<CrewMemberAccessResponse> members = crewPermissionService.listCrewMemberAccess(accountId, crewId).stream()
                .map(member -> new CrewMemberAccessResponse(
                        member.accountId(), member.displayName(), member.crewRole().name(), member.partyManager()
                ))
                .toList();
        return ResponseEntity.ok(ApiResponse.success(200, "Crew access retrieved", members));
    }

    @DeleteMapping("/crews/{crewId}/party-managers/{targetAccountId}")
    public ResponseEntity<ApiResponse<Void>> revokePartyManager(
            @CurrentAccount Long accountId,
            @PathVariable Long crewId,
            @PathVariable Long targetAccountId
    ) {
        crewPermissionService.revokePartyManager(accountId, crewId, targetAccountId);
        return ResponseEntity.ok(ApiResponse.success(200, "Party manager removed"));
    }

    public record PartyManagerRequest(@NotNull Long accountId) { }

    public record CrewMemberAccessResponse(Long accountId, String displayName, String crewRole, boolean partyManager) { }

    public record PartyManagerAssignmentResponse(Long crewId, Long accountId, Long grantedByAccountId) {
        static PartyManagerAssignmentResponse from(CrewPartyManagerAssignment assignment) {
            return new PartyManagerAssignmentResponse(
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
