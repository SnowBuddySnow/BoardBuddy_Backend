# 전환 테스트 입력

`legacy-schema/`는 배포된 develop `4c47cb96013457104993ec9538de6b32cd8cfd64`의 Atlas desired state와 staging에 보존된 이전 `stay_announcements` 선언(`adfe7e9`)을 담은 테스트 입력입니다. 마이그레이션 이력이 아니며 운영 DB에 이 SQL을 직접 실행하지 않습니다. 테스트는 비어 있는 폐기용 DB를 이 스키마로 만들고 합성 데이터를 넣어 기존→expand→backfill→contract 과정을 재현합니다.

시즌방이 없는 ACTIVE/INACTIVE 크루는 그대로 유지하고, 원본 정책 없이 숙박일이 있는 크루와 비어 있지 않은 구 숙박 알림 테이블은 contract를 막아야 합니다. 구 알림 테이블은 확장 시 보존하며, 알림 메시지 내용과 타임스탬프도 스냅샷으로 비교합니다.

`--legacy-ddl /path/to/staging-schema.sql`은 읽기 전용 Atlas inspection에서 얻은 schema-only SQL을 폐기 DB에 적재합니다. 우선 커밋된 baseline과 차이가 없는지 확인하고 같은 합성 데이터 검증을 실행합니다. 실제 행이 들어 있는 dump는 입력으로 사용하지 않습니다. 이 옵션도 기존 MySQL 8.4/폐기 DB 검사와 격리를 유지합니다.

`rehearse.py --baseline production`은 배포된 `041da8a`처럼 `window_count_version`이 없는 구 스키마·시드로 같은 확장→백필→검증→축소를 재현하고 기존 행이 버전 1로 보존되는지 확인합니다. `test_expand.py`는 Docker 없이 `expand.py`를 검사합니다. 운영 배포본 `041da8a`처럼 `window_count_version`이 없는 구 정책 선언은 버전 1 컬럼·제약이 추가된 채 확장되고, 컬럼이 있는 이 baseline은 그대로 보존되어야 합니다.

expand는 배포된 `chk_social_identities_provider`(KAKAO, NAVER)를 그대로 유지하고, APPLE을 허용하는 확장은 contract에서 적용됩니다. Sign in with Apple은 `APPLE_SIGN_IN_AUDIENCES`를 설정하기 전까지 꺼져 있으므로 그 사이에 APPLE 행이 생기지 않습니다.
