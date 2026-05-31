package com.boardbuddies.boardbuddiesserver.dto.reservation;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.List;

@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReservationRequest {

    @JsonProperty("crew_id")
    private Long crewId;

    private List<LocalDate> dates;

    /**
     * 게스트 예약인 경우 게스트 ID (일반 예약인 경우 null)
     */
    @JsonProperty("guest_id")
    private Long guestId;

    /**
     * 관리자가 타인의 예약을 삭제할 때 사용 (optional)
     * 일반 사용자는 본인 예약만 삭제 가능하므로 이 필드 무시됨
     */
    @JsonProperty("target_user_id")
    private Long targetUserId;
}
