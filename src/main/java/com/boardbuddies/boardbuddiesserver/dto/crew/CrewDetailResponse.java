package com.boardbuddies.boardbuddiesserver.dto.crew;

import com.boardbuddies.boardbuddiesserver.domain.Crew;
import com.boardbuddies.boardbuddiesserver.domain.DayOfWeek;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 크루 상세 조회 응답
 */
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CrewDetailResponse {

    /**
     * 크루 ID
     */
    @JsonProperty("crew_id")
    private Long crewId;

    /**
     * 크루명
     */
    @JsonProperty("name")
    private String name;

    /**
     * 대학교명
     */
    @JsonProperty("univ")
    private String univ;

    /**
     * 예약 오픈 시작 요일
     * SUNDAY, MONDAY, ..., SATURDAY
     */
    @JsonProperty("reservation_day")
    private DayOfWeek reservationDay;

    /**
     * 예약 오픈 시간 (HH:MM:SS)
     */
    @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "HH:mm")
    @JsonProperty("reservation_time")
    private LocalTime reservationTime;

    /**
     * 예약 오픈 오프셋 (며칠 전에 예약 오픈할지)
     */
    @JsonProperty("reservation_offset")
    private Integer reservationOffset;

    /**
     * 일별 수용 인원
     */
    @JsonProperty("dailyCapacity")
    private Integer dailyCapacity;

    /**
     * 크루 상태
     */
    @JsonProperty("status")
    private String status;

    /**
     * 생성일시
     */
    @JsonProperty("created_at")
    private LocalDateTime createdAt;

    /**
     * 수정일시
     */
    @JsonProperty("updated_at")
    private LocalDateTime updatedAt;

    /**
     * 회장 이름
     */
    @JsonProperty("president_name")
    private String presidentName;

    /**
     * 현재 부원 수 (회장 포함)
     */
    @JsonProperty("member_count")
    private Integer memberCount;

    @JsonProperty("profile_image_url")
    private String profileImageUrl;

    /**
     * 시즌방 제한 여부
     */
    @JsonProperty("isCapacityLimited")
    private Boolean isCapacityLimited;

    /**
     * 예약 기간 제한 일수
     * 0: 제한 안함, 양수: 제한 일수
     */
    @JsonProperty("reservationPeriodLimitDays")
    private Integer reservationPeriodLimitDays;

    public static CrewDetailResponse from(Crew crew) {
        return CrewDetailResponse.builder()
                .crewId(crew.getId())
                .name(crew.getName())
                .univ(crew.getUniv())
                .reservationDay(crew.getReservationDay())
                .reservationTime(crew.getReservationTime())
                .reservationOffset(crew.getReservationOffset())
                .dailyCapacity(crew.getDailyCapacity())
                .status(crew.getStatus())
                .createdAt(crew.getCreatedAt())
                .updatedAt(crew.getUpdatedAt())
                .profileImageUrl(crew.getProfileImageUrl())
                .isCapacityLimited(crew.getIsCapacityLimited())
                .reservationPeriodLimitDays(crew.getReservationPeriodLimitDays())
                .build();
    }

    /**
     * Crew 엔티티로부터 DTO 생성
     * 
     * @param crew          크루 엔티티
     * @param presidentName 회장 이름
     * @param memberCount   부원 수
     * @return 크루 상세 응답 DTO
     */
    public static CrewDetailResponse from(Crew crew, String presidentName, Integer memberCount) {
        return CrewDetailResponse.builder()
                .crewId(crew.getId())
                .name(crew.getName())
                .univ(crew.getUniv())
                .reservationDay(crew.getReservationDay())
                .reservationTime(crew.getReservationTime())
                .reservationOffset(crew.getReservationOffset())
                .dailyCapacity(crew.getDailyCapacity())
                .status(crew.getStatus())
                .createdAt(crew.getCreatedAt())
                .updatedAt(crew.getUpdatedAt())
                .presidentName(presidentName)
                .memberCount(memberCount)
                .profileImageUrl(crew.getProfileImageUrl())
                .isCapacityLimited(crew.getIsCapacityLimited())
                .reservationPeriodLimitDays(crew.getReservationPeriodLimitDays())
                .build();
    }
}
