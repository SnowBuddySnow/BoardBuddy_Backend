package com.boardbuddies.boardbuddiesserver.api;

import com.boardbuddies.boardbuddiesserver.config.CurrentUser;
import com.boardbuddies.boardbuddiesserver.dto.common.ApiResponse;
import com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationDayDetailResponse;
import com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationMultiResponse;
import com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationRequest;
import com.boardbuddies.boardbuddiesserver.service.ReservationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/crews")
@RequiredArgsConstructor
public class ReservationController {

        private final ReservationService reservationService;

        /**
         * 시즌방 예약 (일괄 신청)
         * 
         * POST /api/crews/{crewId}/reservations
         * 
         * @param userId  현재 로그인한 사용자 ID
         * @param crewId  크루 ID
         * @param request 예약 요청 (날짜 목록)
         * @return 예약 결과
         */
        @PostMapping("/{crewId}/reservations")
        public ResponseEntity<ApiResponse<ReservationMultiResponse>> reserve(
                        @CurrentUser Long userId,
                        @PathVariable Long crewId,
                        @RequestBody ReservationRequest request) {

                ReservationMultiResponse response = reservationService.reserve(userId, crewId, request);

                // 모든 예약이 실패한 경우
                if (response.getSummary().getSucceeded() == 0) {
                        // 중복 예약으로 인한 실패인지 확인
                        boolean allDuplicated = response.getResults().stream()
                                        .allMatch(r -> "duplicated".equals(r.getStatus()));
                        
                        if (allDuplicated) {
                                // 모두 중복 예약인 경우 409 Conflict
                                ApiResponse<ReservationMultiResponse> errorResponse = new ApiResponse<>(
                                                409, "모든 예약이 중복되어 신청에 실패했습니다.", response);
                                return ResponseEntity.status(HttpStatus.CONFLICT).body(errorResponse);
                        } else {
                                // 다른 이유로 실패한 경우 400 Bad Request
                                ApiResponse<ReservationMultiResponse> errorResponse = new ApiResponse<>(
                                                400, "예약 신청에 실패했습니다.", response);
                                return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(errorResponse);
                        }
                }
                
                // 일부 또는 전체 성공한 경우
                String message = response.getSummary().getSucceeded() == response.getSummary().getRequested()
                                ? "예약 신청 완료"
                                : "일부 예약 신청 완료";
                
                return ResponseEntity.status(HttpStatus.CREATED)
                                .body(ApiResponse.success(201, message, response));
        }

        /**
         * 예약 취소 (일괄 취소)
         * 
         * DELETE /api/crews/{crewId}/reservations
         */
        @DeleteMapping("/{crewId}/reservations")
        public ResponseEntity<ApiResponse<Void>> cancel(
                        @CurrentUser Long userId,
                        @PathVariable Long crewId,
                        @RequestBody ReservationRequest request) {

                reservationService.cancel(userId, crewId, request);

                return ResponseEntity.ok(
                                ApiResponse.success(200, "예약 취소 완료"));
        }

        /**
         * 예약 삭제 (단건 - reservation_id 기반)
         * 
         * DELETE /api/crews/{crewId}/reservations/{reservationId}
         * 
         * 권한:
         * - 본인의 예약: 삭제 가능
         * - 크루 운영진(MANAGER 이상): 모든 멤버의 예약 삭제 가능
         * - DEV: 모든 예약 삭제 가능
         * 
         * @param userId        현재 로그인한 사용자 ID
         * @param crewId        크루 ID
         * @param reservationId 삭제할 예약 ID
         * @return 성공 응답
         */
        @DeleteMapping("/{crewId}/reservations/{reservationId}")
        public ResponseEntity<ApiResponse<Void>> deleteReservation(
                        @CurrentUser Long userId,
                        @PathVariable Long crewId,
                        @PathVariable Long reservationId) {

                reservationService.deleteReservation(userId, crewId, reservationId);

                return ResponseEntity.ok(
                                ApiResponse.success(200, "예약 삭제 완료"));
        }

        /**
         * 예약 상세 조회 (단건 - reservation_id 기반)
         * 
         * GET /api/crews/{crewId}/reservations/{reservationId}
         * 
         * @param userId        현재 로그인한 사용자 ID
         * @param crewId        크루 ID
         * @param reservationId 예약 ID
         * @return 예약 상세 정보
         */
        @GetMapping("/{crewId}/reservations/{reservationId}")
        public ResponseEntity<ApiResponse<com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationDetailResponse>> getReservationDetail(
                        @CurrentUser Long userId,
                        @PathVariable Long crewId,
                        @PathVariable Long reservationId) {

                com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationDetailResponse response = reservationService
                                .getReservationDetail(userId, crewId, reservationId);

                return ResponseEntity.ok(
                                ApiResponse.success(200, "예약 상세 조회 완료", response));
        }

        /**
         * 날짜별 예약 상세 조회 (단건 - 캘린더 클릭 시)
         * 
         * GET /api/crews/{crewId}/reservations/detail?date=2023-11-01
         */
        @GetMapping("/{crewId}/reservations/detail")
        public ResponseEntity<ApiResponse<ReservationDayDetailResponse>> getDayReservationDetail(
                        @CurrentUser Long userId,
                        @PathVariable Long crewId,
                        @RequestParam java.time.LocalDate date) {

                ReservationDayDetailResponse response = reservationService
                                .getDayReservationDetail(userId, crewId, date);

                return ResponseEntity.ok(
                                ApiResponse.success(200, "예약 상세 조회 완료", response));
        }

        /**
         * 내 예약 내역 (이번주 + 다음주) 조회 - 메인 화면용
         * 
         * GET /api/crews/my-calendar
         */
        @GetMapping("/my-calendar")
        public ResponseEntity<ApiResponse<java.util.List<com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationCalendarResponse>>> getMyCalendar(
                        @CurrentUser Long userId) {

                java.util.List<com.boardbuddies.boardbuddiesserver.dto.reservation.ReservationCalendarResponse> response = reservationService
                                .getMyCalendarReservations(userId);

                return ResponseEntity.ok(
                                ApiResponse.success(200, "내 예약 조회 완료", response));
        }

        /**
         * 강습 신청
         * 예약이 확정된 날에만 신청 가능
         * 
         * POST /api/crews/{crewId}/reservations/{reservationId}/teaching
         */
        @PostMapping("/{crewId}/reservations/{reservationId}/teaching")
        public ResponseEntity<ApiResponse<Void>> applyTeaching(
                        @CurrentUser Long userId,
                        @PathVariable Long crewId,
                        @PathVariable Long reservationId) {

                reservationService.applyTeaching(userId, crewId, reservationId);

                return ResponseEntity.ok(
                                ApiResponse.success(200, "강습 신청 완료"));
        }

        /**
         * 강습 취소
         * 
         * DELETE /api/crews/{crewId}/reservations/{reservationId}/teaching
         */
        @DeleteMapping("/{crewId}/reservations/{reservationId}/teaching")
        public ResponseEntity<ApiResponse<Void>> cancelTeaching(
                        @CurrentUser Long userId,
                        @PathVariable Long crewId,
                        @PathVariable Long reservationId) {

                reservationService.cancelTeaching(userId, crewId, reservationId);

                return ResponseEntity.ok(
                                ApiResponse.success(200, "강습 취소 완료"));
        }
}
