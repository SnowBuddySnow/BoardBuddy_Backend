# Shared Season House (다중 크루 시즌방 공동 사용)

2개 이상의 크루가 하나의 물리적 시즌방(`season_houses`)을 공동 운영·예약할 수 있도록 시즌방과 크루 설정을 분리한 아키텍처 및 운영 가이드입니다.

## 핵심 도메인 규칙

1. **물리 공간(`season_houses`) vs 크루(`crews`) 분리**
   - `season_houses`: 이름, 활성화 여부, 일일 총 정원($C$), 정원 제한 여부, 공통 예약 오픈 요일·시각·오프셋·기간, 공통 취소 마감, 방 전체 게스트 총 한도, 낙관적 락 `version`.
   - `season_house_crews`: 크루–시즌방 매핑, 역할(`OWNER` / `CO_HOST`), 보장석(`guaranteed_capacity`), 캘린더 약칭(`display_label`, 최대 12자), 배지 컬러(`badge_color`), 크루별 강습·게스트 승인/요금 옵션.
   - `active_crew_key` 유니크 제약으로 당장은 크루당 활성 시즌방 1개를 보장하며, 향후 다중 시즌방 확장 시 해당 제약만 제거하면 됩니다.
2. **보장석 쿼터 & 운영진 직접 승인**
   - 모든 활성 크루 보장석의 합은 항상 방 총 정원 이하 ($\sum G_i \le C$), 잔여 자리는 공용 풀.
   - 자동 확정: 방 총 정원 이내이고, 자기 보장석 이내($u_k < G_k$)이거나 공용 잔여석($C - \sum \max(u_j, G_j) > 0$)이 있을 때 자동 `CONFIRMED`.
   - 쿼터 초과 대기자(`CREW_QUOTA_FULL`) 및 방 만석 대기자(`HOUSE_FULL`)는 연결된 양쪽 크루 운영진 누구나 `POST /api/season-houses/{id}/reservations/{reservationId}/approve-waitlist`로 직접 승인 가능:
     - $U < C$: 타 크루 미사용 보장석 활용 승인(상대 크루 운영진에게 알림).
     - $U \ge C$: `allowCapacityOverride: true` 명시 시 2차 확인 후 총 정원 초과 승인 허용.
3. **권한 및 프라이버시 경계**
   - 공통 설정·보장석·대기자 승인은 연결된 모든 크루 운영진이 동등하게 수행 (`expectedVersion` 낙관적 락 + `manager_action_logs.season_house_id` 감사 로그 + 상대 크루 운영진 알림).
   - 이용권(`season_pass_plans`, `member_season_passes`), 정산(`stay_charges`), 운영진 메모·벌점(`crew_member_manager_notes`)은 철저히 `booking_crew_id` / `membership_id` 기준으로 크루별 격리.
   - 일별 숙박자 현황 및 매트릭스에서는 타 크루 숙박자의 실명·크루명·약칭·컬러 배지를 공유.
4. **초대 링크 연결**
   - `season_house_invitations` (SHA-256 `token_hash`, 1회용, 기본 만료 72시간).
   - 수락 크루에 기존 단독 시즌방이 있고 미래 활성 예약이 0건이면 확인(`replaceEmptyExisting: true`) 후 전환; 미래 예약이 남아있으면 차단.

## 프로덕션 / 스테이징 1회성 백필 런북

Atlas 선언적 스키마 적용 전, 기존 데이터가 있는 환경에서는 아래 순서로 수동 백필을 수행합니다 (`docs/database-schema.md`의 Manual Data Operations 절차 준수).

```sql
-- 1. 기존 season_house_policies(또는 crews의 구 시즌방 컬럼)로부터 season_houses 생성
--    (신규 테이블을 먼저 생성한 뒤 실행)
INSERT INTO season_houses (
    public_code, name, is_active, daily_capacity, capacity_limited,
    open_day_of_week, open_time_kst, open_offset_days, booking_window_days, window_count_version,
    cancel_cutoff_day_offset, cancel_cutoff_time_kst, guest_daily_capacity,
    updated_by_account_id, created_at, updated_at
)
SELECT
    CONCAT('SH', LPAD(c.id, 9, '0')),
    LEFT(CONCAT(c.name, ' 시즌방'), 80),
    p.is_active, p.daily_capacity, p.capacity_limited,
    p.open_day_of_week, p.open_time_kst, p.open_offset_days, p.booking_window_days, p.window_count_version,
    p.cancel_cutoff_day_offset, p.cancel_cutoff_time_kst, p.guest_daily_capacity,
    p.updated_by_account_id, p.created_at, p.updated_at
FROM crews c
JOIN season_house_policies p ON p.crew_id = c.id;

-- 2. 각 크루를 자신의 시즌방에 OWNER로 연결
INSERT INTO season_house_crews (
    season_house_id, crew_id, role, status, guaranteed_capacity,
    badge_color, teaching_enabled, guest_enabled, guest_approval_mode,
    guest_per_night_fee_krw, joined_at
)
SELECT
    sh.id, c.id, 'OWNER', 'ACTIVE', 0,
    'BLUE', p.teaching_enabled, p.guest_enabled, p.guest_approval_mode,
    p.guest_per_night_fee_krw, c.created_at
FROM crews c
JOIN season_house_policies p ON p.crew_id = c.id
JOIN season_houses sh ON sh.public_code = CONCAT('SH', LPAD(c.id, 9, '0'));

-- 3. reservation_days.season_house_id 및 reservations.booking_crew_id 백필
UPDATE reservation_days rd
JOIN season_house_crews shc ON shc.crew_id = rd.crew_id AND shc.status = 'ACTIVE'
SET rd.season_house_id = shc.season_house_id
WHERE rd.season_house_id IS NULL;

UPDATE reservations r
JOIN reservation_days rd ON rd.id = r.reservation_day_id
SET r.booking_crew_id = rd.crew_id
WHERE r.booking_crew_id IS NULL;

-- 4. 누락 검증 (모두 0이어야 함)
SELECT COUNT(*) AS missing_days FROM reservation_days WHERE season_house_id IS NULL;
SELECT COUNT(*) AS missing_bookings FROM reservations WHERE booking_crew_id IS NULL;
```
