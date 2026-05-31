package com.boardbuddies.boardbuddiesserver.domain;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * 크루 엔티티
 */
@Entity
@Table(name = "crew")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class Crew {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 크루명
     */
    @Column(nullable = false, length = 50)
    private String name;

    /**
     * 대학교명
     */
    @Column(nullable = false, length = 50)
    private String univ;

    /**
     * 예약 오픈 시작 요일 (SUNDAY(0) ~ SATURDAY(6))
     */
    @Enumerated(EnumType.STRING)
    @Column(nullable = true, length = 10)
    private DayOfWeek reservationDay;

    /**
     * 예약 오픈 시간 (HH:MM:SS)
     */
    @Column(nullable = true)
    private LocalTime reservationTime;

    /**
     * 예약 오픈 오프셋 (며칠 전에 예약 오픈할지)
     */
    @Column(nullable = true)
    private Integer reservationOffset;

    /**
     * 크루 상태 (ACTIVE, INACTIVE 등)
     */
    @Column(nullable = false, length = 20)
    @Builder.Default
    private String status = "ACTIVE";

    /**
     * 크루 PIN (가입 신청 시 필요)
     */
    @Column(nullable = false)
    private Integer crewPIN;

    /**
     * 일별 수용 인원 (기본값 20)
     */
    @Column(nullable = false)
    @Builder.Default
    private Integer dailyCapacity = 20;

    /**
     * 크루 프로필 이미지 URL
     */
    @Column(length = 500)
    private String profileImageUrl;

    /**
     * 시즌방 인원 제한 여부 (기본값: true = 제한함)
     */
    @Column(nullable = false)
    @Builder.Default
    private Boolean isCapacityLimited = true;

    /**
     * 예약 기간 제한 일수 (기본값: 7일)
     * 0: 제한 안함, 양수: 제한 일수
     */
    @Column(nullable = false)
    @Builder.Default
    private Integer reservationPeriodLimitDays = 7;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(nullable = false)
    private LocalDateTime updatedAt;

    // === 비즈니스 메서드 ===

    /**
     * PIN 일치 여부 확인
     */
    public boolean verifyPIN(Integer pin) {
        return this.crewPIN.equals(pin);
    }

    /**
     * 크루 이름 수정
     */
    public void updateName(String name) {
        this.name = name;
    }

    /**
     * 크루 PIN 수정
     */
    public void updateCrewPIN(Integer crewPIN) {
        this.crewPIN = crewPIN;
    }

    /**
     * 예약 오픈 시작 요일 수정
     */
    public void updateReservationDay(DayOfWeek reservationDay) {
        this.reservationDay = reservationDay;
    }

    /**
     * 예약 오픈 시간 수정
     */
    public void updateReservationTime(LocalTime reservationTime) {
        this.reservationTime = reservationTime;
    }

    /**
     * 예약 오픈 오프셋 수정
     */
    public void updateReservationOffset(Integer reservationOffset) {
        this.reservationOffset = reservationOffset;
    }

    /**
     * 일별 수용 인원 수정
     */
    public void updateDailyCapacity(Integer dailyCapacity) {
        this.dailyCapacity = dailyCapacity;
    }

    /**
     * 크루 프로필 이미지 수정
     */
    public void updateProfileImage(String profileImageUrl) {
        this.profileImageUrl = profileImageUrl;
    }

    /**
     * 시즌방 인원 제한 여부 수정
     */
    public void updateCapacityLimit(Boolean isCapacityLimited) {
        this.isCapacityLimited = isCapacityLimited;
    }

    /**
     * 예약 기간 제한 일수 수정
     * @param reservationPeriodLimitDays 0: 제한 안함, 양수: 제한 일수
     */
    public void updateReservationPeriodLimitDays(Integer reservationPeriodLimitDays) {
        if (reservationPeriodLimitDays != null && reservationPeriodLimitDays < 0) {
            throw new IllegalArgumentException("예약 기간 제한 일수는 0 이상이어야 합니다.");
        }
        this.reservationPeriodLimitDays = reservationPeriodLimitDays;
    }
}
