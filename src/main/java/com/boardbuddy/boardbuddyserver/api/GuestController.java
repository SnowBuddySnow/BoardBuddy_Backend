package com.boardbuddy.boardbuddyserver.api;

import com.boardbuddy.boardbuddyserver.config.CurrentUser;
import com.boardbuddy.boardbuddyserver.dto.common.ApiResponse;
import com.boardbuddy.boardbuddyserver.dto.guest.GuestCreateRequest;
import com.boardbuddy.boardbuddyserver.dto.guest.GuestResponse;
import com.boardbuddy.boardbuddyserver.service.GuestService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/guests")
@RequiredArgsConstructor
public class GuestController {

    private final GuestService guestService;

    /**
     * 게스트 등록
     * POST /api/guests
     */
    @PostMapping
    public ResponseEntity<ApiResponse<GuestResponse>> createGuest(
            @CurrentUser Long userId,
            @RequestBody GuestCreateRequest request) {

        GuestResponse response = guestService.createGuest(userId, request);

        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(201, "게스트 등록 완료", response));
    }

    /**
     * 게스트 조회
     * GET /api/guests/{guestId}
     */
    @GetMapping("/{guestId}")
    public ResponseEntity<ApiResponse<GuestResponse>> getGuest(
            @CurrentUser Long userId,
            @PathVariable Long guestId) {

        GuestResponse response = guestService.getGuest(userId, guestId);

        return ResponseEntity.ok(
                ApiResponse.success(200, "게스트 조회 완료", response));
    }
}

