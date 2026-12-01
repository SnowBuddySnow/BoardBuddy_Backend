# 전환 테스트 입력

`legacy-schema/`는 배포된 develop `4c47cb96013457104993ec9538de6b32cd8cfd64`의 Atlas desired state를 그대로 보관한 테스트 입력입니다. 마이그레이션 이력이 아니며 운영 DB에 이 SQL을 직접 실행하지 않습니다. 테스트는 비어 있는 폐기용 DB를 이 스키마로 만들고 합성 데이터를 넣어 기존→expand→backfill→contract 과정을 재현합니다.
