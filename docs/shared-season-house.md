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
     - 총 정원 또는 방 전체 게스트 한도가 찬 경우: `allowCapacityOverride: true` 명시 시 2차 확인 후 해당 한도 초과 승인 허용 (`CAPACITY_OVERRIDE_REQUIRED` 409).
3. **권한 및 프라이버시 경계**
   - **시즌방 설정**(공통 정원·오픈 시각·취소 마감·방 전체 게스트 한도·크루별 보장석·캘린더 표시)과 대기자 승인은 연결된 모든 크루 운영진이 동등하게 수행 (`expectedVersion` 낙관적 락 + `manager_action_logs.season_house_id` 감사 로그 + 상대 크루 운영진 알림).
   - **크루 설정** 및 크루 개별 옵션(강습 신청 허용, 게스트 예약 허용·승인 방식·1박 요금), 이용권(`season_pass_plans`, `member_season_passes`), 정산(`stay_charges`), 운영진 메모·벌점(`crew_member_manager_notes`)은 철저히 소속 크루 운영진에게만 격리.
   - 일별 숙박자 현황 및 매트릭스에서는 타 크루 숙박자의 실명·크루명·약칭·컬러 배지를 공유. 타 크루 개별 옵션/요금은 `null`로 가립니다 (플랫폼 관리자 예외). 게스트 전화번호·인증 시각은 소속 크루 조회에서만 제공하며 Web은 가린 필드를 비공개로 표시합니다.
   - 게스트 심사·예약 취소·숙박 완료는 소속 크루 운영진만 수행합니다 (플랫폼 관리자 예외). 타 크루 매트릭스 셀에는 읽기 전용 상태와 대기 직접 승인만 제공합니다. 게스트 행도 셀의 `bookingCrewId`로 날짜별 소속을 판별합니다.
   - 기존 크루 정보 수정 `PATCH /api/crews/{crewId}/info`는 크루 기본 정보만 수정합니다. 시즌방 정책 필드를 보내면 400으로 거절하며 전용 시즌방 정책/크루 연결 API를 사용해야 합니다.
4. **초대 링크 연결**
   - `season_house_invitations` (SHA-256 `token_hash`, 1회용, 기본 만료 72시간).
   - 수락 크루에 기존 단독 시즌방이 있고 미래 활성 예약이 0건이면 확인(`replaceEmptyExisting: true`) 후 전환; 미래 예약이 남아있으면 차단.
   - 초대 대상 방과 발급 크루의 활성 연결을 발급·조회·수락 시 확인합니다. 같은 크루의 동시 연결로 활성 연결 유니크 제약을 위반하면 `ALREADY_CONNECTED` 409로 응답합니다.
5. **연결 해제·정산·버전**
   - `DELETE /api/season-houses/{id}/crews/{crewId}`는 `expectedVersion`이 필수입니다. 오래된 버전은 `VERSION_CONFLICT` 409, 미완료 예정 예약이 있으면 `UPCOMING_BOOKINGS_EXIST` 409로 응답하고 `cancelFutureBookings=true`로 확인 후 일괄 취소합니다.
   - 오늘의 숙박 완료 기록은 보존합니다. 숙박일 잠금 후 공통 취소 경로로 미완료 예약을 취소하고 미납 이용 정산만 제거합니다. 납부·면제·환불 이력은 보존하며 자동 환불을 수행하지 않습니다.
   - 해제한 크루의 보장석을 반환해 잔류 크루 대기자를 승격하고 알림을 생성합니다. 해당 날짜에 해제 크루 예약이 없어도 반환된 보장석을 적용합니다.
   - Web은 정책 값과 읽은 버전을 한 스냅샷으로 유지합니다. 검증된 자기 이름/크루 연결 저장의 정확한 +1 응답만 정책 버전을 전진시키며, 일반 재조회는 오래된 편집의 기준 버전을 바꾸지 않습니다. 충돌 복구와 연결 해제 후에는 부모·정책 폼을 함께 다시 읽습니다.

## 정책 승인 상태

위 A13 정책(연결 크루 운영진의 시즌방 설정 동등 편집·크루별 설정/개별 옵션의 소속 크루 격리·타 크루 실명 공유·명시적 2차 확인 기반 정원 초과 승인)은 **2026-12-01 유지관리자 승인 확정(Accepted)**되었습니다. 별도로 기존 운영 데이터의 확장→백필→검증→축소는 아래 절차를 따르는 점검 시간 출시 작업으로 진행합니다.

## 기존 데이터가 있는 환경의 전환 절차

이 PR의 최종 desired state를 기존 DB에 바로 적용하면 기존 정책과 숙박일의 크루 연결을 잃을 수 있습니다. 일반 배포의 single/bridge 경로는 백업 검증 후, Atlas 적용 전에 구 정책 테이블·구 크루 컬럼·전환 중 nullable 컬럼을 읽기 전용으로 검사하여 배포를 중단합니다. 환경변수 우회는 제공하지 않습니다. 아래 단계는 **별도로 승인받은 점검 시간의 출시 작업**이며 CI 성공이나 PR 병합 승인이 실데이터 백필 승인을 대신하지 않습니다.

Atlas만 구조를 변경합니다. `expand.py`는 중간 desired state를 생성하며, 수동 ALTER/CREATE, 번호 기반 마이그레이션, DB view, Hibernate 자동 변경을 추가하지 않습니다. 기존 MySQL 이미지·명명된 볼륨은 유지합니다.

1. **승인·백업·작업 고정**: 정책 결정을 확정하고 Web/BE의 출시 SHA를 고정합니다. 읽기/쓰기 경로, background job, 관리자 작업을 모두 점검 모드로 막고 기존 BE를 정지합니다. 최신 압축 백업을 검증하고 폐기 DB에서 복원해 확인합니다. 구 이미지·환경·Compose·`schema-current`·DB 스냅샷을 보관합니다. 점검 중에는 새 방·초대·예약·정산 쓰기를 허용하지 않습니다.
2. **사전 확인**: 배포된 standalone schema가 테스트 기준 `4c47cb96013457104993ec9538de6b32cd8cfd64` 및 보존된 구 `stay_announcements` 선언과 같은지 실제 Atlas diff로 확인합니다. 기존 `season_house_policies`가 모든 숙박일 크루를 포함하는지, 매핑할 크루 ID가 999999999 이하인지, 신규 테이블이 비어 있는지 확인합니다. ACTIVE 상태라도 시즌방 정책·숙박일이 없는 크루는 정상이며 설정이 없는 상태를 보존합니다. 보존된 `stay_announcements`에 행이 있으면 별도 데이터 보존 방안을 검토하기 전에는 contract하지 않습니다. 다르면 이 런북을 적용하지 말고 차이를 검토합니다. 단, 운영(PROD) 배포본 `041da8a`의 선언에는 `season_house_policies.window_count_version`(및 `chk_shp_window_version`)이 없으며 이 차이만 허용합니다. `expand.py`는 이 컬럼이 없는 구 선언에 `INT NOT NULL DEFAULT 1`과 1/2 제약을 추가해 기존 행을 버전 1(기존 N+1 날짜 의미)로 보존하고, 이미 컬럼이 있는 `4c47cb9` 기준은 그대로 둡니다(`test/test_expand.py`). 컬럼 추가는 확장 계획의 ADD로만 나타나야 합니다. 부분 작업 재시도는 아래 매핑 검증 결과와 기존 신규 데이터의 출처를 먼저 확인합니다.
3. **확장**: 배포된 `schema-current`와 이 출시의 최종 schema로 아래 중간 desired state를 생성합니다. `reservation_days.crew_id`, 기존 FK/unique, `season_house_policies`, 기존 알림 context 제약과 구 `stay_announcements` 테이블을 유지하고 새 테이블과 nullable 매핑 컬럼만 추가합니다. 알려지지 않은 구 schema 전용 파일은 자동으로 제거하지 않고 중단합니다. pinned Atlas v1.3.0과 폐기용 MySQL 8.4 dev DB로 validate → dry-run을 수행하고 계획을 보관합니다. **추가 외 DROP/MODIFY/RENAME이 있으면 중단**합니다. 검토한 확장 상태만 Atlas로 적용하고 두 번째 dry-run의 수렴을 확인합니다.

```sh
python3 ops/releases/shared-season-house/expand.py \
  --legacy /opt/boardbuddy/schema-current \
  --target src/main/resources/db/schema \
  --output /secure/release/shared-house-expand
atlas schema validate --url file:///secure/release/shared-house-expand --dev-url "$ATLAS_DEV_URL"
atlas schema apply --env deploy --to file:///secure/release/shared-house-expand \
  --dev-url "$ATLAS_DEV_URL" --dry-run
# 승인된 위 계획을 동일한 --to/--dev-url로 적용한 뒤 dry-run 재검사
```

4. **백필**: 쓰기가 정지되어 있음을 다시 확인하고 `ops/releases/shared-season-house/backfill.sql`을 DB 전용 클라이언트 설정 파일로 실행합니다. 기존 정책 값을 그대로 새 방/OWNER 링크에 복사하고 기존 숙박일 ID·예약 ID를 유지한 채 새 매핑만 채웁니다. `window_count_version`, 강습·게스트 옵션과 요금, 예약 타임스탬프를 보존합니다. 기존 값은 덮어쓰지 않으며 누락분만 채워 재시도할 수 있습니다. SQL 오류가 나면 중단하고 데이터 상태를 확인합니다.
5. **동등성 검증**: `verify.sql`의 모든 결과가 0이어야 합니다. 모든 기존 숙박일 크루의 원본 정책 존재, 정책/링크 개수, 공통 정책·크루별 옵션의 NULL 포함 동등성, 날짜/예약 매핑, 구 `stay_announcements`의 비어 있음을 확인합니다(해당 구 테이블이 없는 환경도 허용). 백업과 예약·이용권·정산·운영 메모·알림의 행 수/ID/금액/상태/타임스탬프 스냅샷도 대조합니다. 실패하면 contract를 적용하지 않습니다. 시즌방 미설정 크루에 기본 정책을 만들어 넣거나 정책 계산 version을 바꾸어 검증을 통과시키지 않습니다.
6. **축소**: 검증 직후, 쓰기 정지 상태에서 최종 `src/main/resources/db/schema`를 대상으로 Atlas dry-run을 보관합니다. 기존 정책 테이블·숙박일 크루 컬럼 및 비어 있음을 확인한 구 `stay_announcements` 제거와 새 매핑의 NOT NULL 전환 등 파괴적 변경은 이 별도 출시 승인에서 검토합니다. 승인한 계획만 `--var allow_destructive=true`로 적용하고 다시 dry-run으로 수렴을 확인합니다. 최종 schema 디렉터리와 SHA를 원자적으로 `schema-current`에 게시합니다.
7. **기동·검증·쓰기 재개**: 같은 SHA의 BE 이미지를 `ddl-auto=validate`로 기동해 내부/공개 health·readiness·revision을 확인합니다. 단일 크루의 기존 정책/예약/정산, 두 크루의 초대·정원 경쟁·개인정보 격리를 점검하고 BE 호환 확인 후 Web을 반영합니다. 모든 검증이 끝나야 쓰기를 재개합니다. 이후 일반 배포는 전환 차단 검사를 통과할 수 있습니다.

### 실패 및 롤백 경계

확장·백필 단계의 실패는 기존 원본을 유지하므로 contract를 중단하고 점검 모드에서 원인을 확인합니다. 원본 수정이나 무조건 재실행으로 진행하지 않습니다. contract 이후에는 구 이미지 단독 재기동이 안전한 롤백이 아닙니다. 쓰기 재개 전의 검증된 전체 DB 백업, 구 schema, 이미지/환경을 함께 복구하고 revision·정책·예약 수를 재검증합니다. 쓰기 재개 후 롤백은 새 데이터 보존 방안을 별도로 검토해야 합니다. 일반 배포의 이미지 복구는 DB 데이터 변환을 되돌리지 않습니다.

### 자동화 증거와 한계

`ops/releases/shared-season-house/test/rehearse.py`는 MySQL 8.4.10의 폐기 컨테이너에서 배포된 구 schema와 합성 데이터를 읽어 **Atlas 확장 → 백필 → 누락 재시도/정책 변조 감지 → 축소/수렴**을 검증합니다. 예약·대기·취소·이용 완료, 게스트, 이용권, 납부된 정산, 운영 메모의 기존 값과 타임스탬프를 비교합니다. CI의 Backend Schema and Operations에서 실행하고 두 Atlas 계획을 artifact로 보관합니다.

```sh
python3 ops/releases/shared-season-house/test/rehearse.py --atlas "$(command -v atlas)" --docker
# 읽기 전용 Atlas schema inspect의 schema-only SQL을 폐기 DB에 복제해 같은 검증을 실행할 수 있습니다.
python3 ops/releases/shared-season-house/test/rehearse.py --atlas "$(command -v atlas)" --docker \
  --legacy-ddl /secure/release/staging-schema.sql
```

로컬 합성 데이터/CI 검증은 실제 스테이징·프로덕션 전환이나 백업 복원 완료를 의미하지 않습니다. 실제 실행 승인은 별도로 받고 해당 환경의 사전 diff·백업/복원·점검·전후 검증 결과를 출시 기록으로 남깁니다.
