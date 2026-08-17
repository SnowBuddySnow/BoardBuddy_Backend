package com.boardbuddy.boardbuddyserver.account.ui;

import com.boardbuddy.boardbuddyserver.account.application.UserAdminService;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.crew.domain.CrewRole;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/admin/users")
@RequiredArgsConstructor
public class UserAdminController {

    private final UserAdminService userAdminService;

    @GetMapping
    public ResponseEntity<ApiResponse<List<UserAdminService.UserAdminSummary>>> search(
            @CurrentAccount Long accountId,
            @RequestParam(defaultValue = "") String query,
            @RequestParam(defaultValue = "25") Integer limit
    ) {
        return ResponseEntity.ok(ApiResponse.success(
                200,
                "Users retrieved",
                userAdminService.search(accountId, query, limit)
        ));
    }

    @PatchMapping("/{targetAccountId}/platform-admin")
    public ResponseEntity<ApiResponse<UserAdminService.UserAdminSummary>> updatePlatformAdmin(
            @CurrentAccount Long accountId,
            @PathVariable Long targetAccountId,
            @Valid @RequestBody PlatformAdminRequest request
    ) {
        UserAdminService.UserAdminSummary user = userAdminService.updatePlatformAdmin(
                accountId,
                targetAccountId,
                request.platformAdmin()
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Platform admin access updated", user));
    }

    @PatchMapping("/{targetAccountId}/crews/{crewId}/role")
    public ResponseEntity<ApiResponse<UserAdminService.UserAdminSummary>> updateCrewRole(
            @CurrentAccount Long accountId,
            @PathVariable Long targetAccountId,
            @PathVariable Long crewId,
            @Valid @RequestBody CrewRoleRequest request
    ) {
        UserAdminService.UserAdminSummary user = userAdminService.updateCrewRole(
                accountId,
                targetAccountId,
                crewId,
                request.role()
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Crew role updated", user));
    }

    @PatchMapping("/{targetAccountId}/crews/{crewId}/crew-manager")
    public ResponseEntity<ApiResponse<UserAdminService.UserAdminSummary>> updateCrewManager(
            @CurrentAccount Long accountId,
            @PathVariable Long targetAccountId,
            @PathVariable Long crewId,
            @Valid @RequestBody CrewManagerRequest request
    ) {
        UserAdminService.UserAdminSummary user = userAdminService.updateCrewManager(
                accountId,
                targetAccountId,
                crewId,
                request.crewManager()
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Crew manager access updated", user));
    }

    @PatchMapping("/{targetAccountId}/crews/{crewId}/event-manager")
    public ResponseEntity<ApiResponse<UserAdminService.UserAdminSummary>> updateEventManager(
            @CurrentAccount Long accountId,
            @PathVariable Long targetAccountId,
            @PathVariable Long crewId,
            @Valid @RequestBody EventManagerRequest request
    ) {
        UserAdminService.UserAdminSummary user = userAdminService.updateEventManager(
                accountId,
                targetAccountId,
                crewId,
                request.eventManager()
        );
        return ResponseEntity.ok(ApiResponse.success(200, "Event manager access updated", user));
    }

    public record PlatformAdminRequest(@NotNull Boolean platformAdmin) { }

    public record CrewRoleRequest(@NotNull CrewRole role) { }

    public record CrewManagerRequest(@NotNull Boolean crewManager) { }

    public record EventManagerRequest(@NotNull Boolean eventManager) { }
}
