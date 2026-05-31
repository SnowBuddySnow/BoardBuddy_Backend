package com.boardbuddies.boardbuddiesserver.dto.reservation;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 예약 상세 조회 응답 DTO
 */
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReservationDetailResponse {

    @JsonProperty("reservation_id")
    private Long reservationId;

    @JsonProperty("crew_id")
    private Long crewId;

    @JsonProperty("crew_name")
    private String crewName;

    private LocalDate date;

    private String status;

    @JsonProperty("created_at")
    private LocalDateTime createdAt;

    private Boolean teaching;

    // 예약자 정보
    @JsonProperty("user_id")
    private Long userId;

    @JsonProperty("user_name")
    private String userName;

    @JsonProperty("user_role")
    private String userRole;

    // 게스트 정보
    @JsonProperty("is_guest_reservation")
    private Boolean isGuestReservation;

    @JsonProperty("guest_id")
    private Long guestId;

    @JsonProperty("guest_name")
    private String guestName;

    // 추가 정보
    @JsonProperty("can_apply_teaching")
    private Boolean canApplyTeaching;

    @JsonProperty("can_delete")
    private Boolean canDelete;

    @JsonProperty("waiting_position")
    private Integer waitingPosition;
}
