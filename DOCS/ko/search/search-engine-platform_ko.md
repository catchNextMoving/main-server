# 검색엔진 플랫폼

공통 플랫폼은 요청마다 V1 또는 명시적으로 승격한 V2를 선택한다. 승인되지 않은 실험 엔진 구현은 develop/main과 분리한다.

## 계약

- `contentJson.searchPreferences.searchEngineVersion`을 생략하면 활성화된 기본 엔진을 사용한다.
- 기본 엔진이 아닌 엔진은 ADMIN만 선택할 수 있다.
- 접수한 엔진 ID는 `chart_search_request.search_engine_id`에 저장하고 Python의 두 단계 요청에 `search_pipeline_version`으로 그대로 전달한다. wire 필드명은 호환성을 위해 유지하지만 값은 확장 가능한 엔진 ID다.
- `GET /api/v1/chart-search/engine-versions`는 DB registry를 조회한다. 모든 사용자에게 기본 엔진을, ADMIN에게 관리자 선택 가능 엔진을 추가로 노출한다.
- 등록된 엔진은 활성 상태이고 필요한 artifact 수만큼 `ACTIVE` 상태가 충족돼야 선택할 수 있다.
- 접수 후 다른 엔진으로 조용히 우회하지 않는다.

비회원 접수를 포함한 기본 엔진 경로도 enabled·준비 상태를 검사한다. 준비되지 않은 기본 엔진은 `CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE`로 거부하며 운영자가 정상 기본값을 명시적으로 복구해야 한다. V2 전용 V52 스키마와 별도 운영 작업은 [검색 V2 운영](search-v2-operations_ko.md)을 따르고 범용 V40 registry는 변경하지 않는다.

`search_engine_definition`은 엔진 식별자와 선택 정책을 관리한다. `search_engine_artifact_build`는 범용 생명주기 상태만 관리한다. 엔진별 테이블, 벡터 차원, 파티션, 백필, 인덱스, 점수 정책은 이 배포 migration에 넣지 않는다.

## 브랜치 경계

- `develop -> main`에는 registry·요청 라우팅·ADMIN catalog·범용 artifact 생명주기와 명시적으로 검토해 승격한 엔진·migration을 둔다.
- `local`은 로컬 전용 검색엔진의 통합 브랜치다.
- `experiment/*`는 `local`에서 만들고 `local`로 병합한다.
- `develop`의 변경을 `local`로 동기화하되, `local` 전체를 `develop`로 병합하지 않는다.
- 승인된 엔진은 `develop`에서 새 승격 브랜치를 만든 뒤 검토된 구현과 migration만 선택해 옮긴다.

로컬 실험 migration은 별도 위치와 `flyway_local_schema_history`를 사용한다. 따라서 실험 migration 버전은 배포용 Flyway migration과 충돌하거나 다음 migration을 막지 않는다.

모든 엔진에 별도 사이드카가 필요한 것은 아니다. 점수 정책만 다른 엔진은 기존 artifact를 공유할 수 있다. embedding, ANN index, 저장 형태가 다르면 엔진이 별도 artifact를 소유하고 범용 생명주기 테이블에 준비 상태를 등록한다.
