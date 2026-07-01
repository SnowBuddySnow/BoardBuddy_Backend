package com.boardbuddy.boardbuddyserver.notification.ui;

import com.boardbuddy.boardbuddyserver.account.ui.CurrentAccount;
import com.boardbuddy.boardbuddyserver.common.model.ApiResponse;
import com.boardbuddy.boardbuddyserver.notification.application.NotificationService;
import com.boardbuddy.boardbuddyserver.notification.domain.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDateTime;
import java.util.*;

@RestController @RequiredArgsConstructor
public class NotificationController {
    private final NotificationService service;

    @GetMapping("/api/notifications")
    ApiResponse<NotificationService.Feed> feed(@CurrentAccount Long accountId, @RequestParam(defaultValue = "30") int limit) {
        return ApiResponse.success(200, "Notifications retrieved", service.feed(accountId, limit));
    }
    @PatchMapping("/api/notifications/{id}/read")
    ApiResponse<Void> read(@CurrentAccount Long accountId, @PathVariable Long id) {
        service.markRead(accountId, id); return ApiResponse.success(200, "Notification marked as read");
    }
    @PostMapping("/api/admin/notifications") @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<NotificationService.Item> global(@CurrentAccount Long accountId, @Valid @RequestBody CreateRequest request) {
        return ApiResponse.success(201, "Global notification created", service.createGlobal(accountId, request.command()));
    }
    @PostMapping("/api/crews/{crewId}/notifications") @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<List<NotificationService.Item>> manager(@CurrentAccount Long accountId, @PathVariable Long crewId,
                                                         @Valid @RequestBody ManagerCreateRequest request) {
        return ApiResponse.success(201, "Crew notification created", service.createManager(accountId, crewId,
                new NotificationService.ManagerCreateCommand(request.audienceType(), request.accountIds(), request.message().command())));
    }

    public record CreateRequest(@NotBlank @Size(max=60) String type, @NotBlank @Size(max=120) String title,
            @NotBlank @Size(max=1000) String body, @Size(max=500) String actionUrl, Set<NotificationChannel> channels,
            LocalDateTime publishedAt, LocalDateTime expiresAt) {
        NotificationService.CreateCommand command() { return new NotificationService.CreateCommand(type, title, body, actionUrl, channels, publishedAt, expiresAt); }
    }
    public record ManagerCreateRequest(@NotNull NotificationAudienceType audienceType, List<Long> accountIds, @NotNull @Valid CreateRequest message) {}
}
