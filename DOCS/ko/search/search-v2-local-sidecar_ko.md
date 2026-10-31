# 로컬 검색 V2 사이드카 운영

## 목적

이 문서는 `local`과 `experiment/*` 브랜치에서만 쓰는 V2 구현을 다룬다. 공통 registry와 요청 라우팅은 배포 가능한 [검색엔진 플랫폼](search-engine-platform_ko.md)이 소유하고, V2 물리 구조·백필·인덱스·점수 정책은 배포용 migration과 분리한다.

## 요청 계약

- 기본 검색 파이프라인은 `v1`이다.
- ADMIN만 `contentJson.searchPreferences.searchEngineVersion`에 `v1` 또는 `v2`를 명시할 수 있다.
- 일반 사용자는 이 필드를 보내지 않는다. 일반 사용자가 명시하면 `403 CHAT_SEARCH_ENGINE_VERSION_FORBIDDEN`이다.
- V2 사이드카의 68개 단위가 모두 `ACTIVE`가 아니면 `409 CHAT_SEARCH_ENGINE_VERSION_UNAVAILABLE`이다.
- 접수된 버전은 `chart_search_request.search_engine_id`에 저장하고 `/input-pattern`, `/results` 요청의 최상위 `search_pipeline_version`으로 동일하게 전달한다.
- 검색엔진 버전 목록은 `GET /api/v1/chart-search/engine-versions`에서 조회한다. 일반 사용자에게는 V1만, ADMIN에게는 V1과 V2 및 `selectable` 상태를 반환한다.

프론트 요청 예시:

```json
{
  "resultLimit": 20,
  "searchPreferences": {
    "searchProfile": "fixed_window",
    "searchEngineVersion": "v2"
  }
}
```

Spring에서 Python으로 보내는 필드:

```json
{
  "search_pipeline_version": "v2",
  "search_options": {}
}
```

## 저장 구조

로컬 migration `db/local-migration/V1__create_search_v2_price_sidecar.sql`은 기존 `chart_window_feature_fixed_*`를 변경하거나 기존 행을 다시 쓰지 않고 아래 빈 구조만 만든다.

- `chart_window_price_feature_v2_{12..240}`: 원본 PK와 조회 필터, 가격 벡터만 저장하는 사이드카
- window size 144 이하는 8개 interval leaf, 168 이상은 3개 leaf로 총 68개 단위
- `search_engine_artifact_build`: `engine_id=v2`, `artifact_key=price-v1`인 leaf별 복사 위치, 행 수, 인덱스와 상태
- `chart_window_price_embedding_v2(vector)`: 기존 4채널 embedding에서 정규화된 종가 채널만 추출

로컬 migration 이력은 `flyway_local_schema_history`에 기록한다. 이미 데이터가 있는 공용 스키마는 로컬 버전 `0`으로 baseline한 뒤 로컬 V1을 적용한다. 배포용 `flyway_schema_history`와 버전 공간이 다르므로 이후 V40, V41 같은 일반 migration과 충돌하지 않는다. migration 안에서는 과거 데이터 복사와 HNSW 생성을 수행하지 않는다.

신규 fixed-window 피처 생성은 원본과 V2 사이드카를 같은 트랜잭션에서 함께 upsert/delete한다. 과거 행은 별도 명령이 시장 심볼 단위로 복사하며 `last_market_symbol_id` 이후부터 재개한다.

## 상태 전이

```text
PENDING -> COPYING -> COPIED -> INDEXING -> VALIDATING -> READY -> ACTIVE
                실패 또는 중단 -> FAILED -> 같은 명령 재실행으로 재개
ACTIVE -> READY  (긴급 비활성화)
```

V2 요청 허용 조건은 68개 단위가 모두 `ACTIVE`인 경우뿐이다. `READY`는 데이터와 인덱스 검증은 끝났지만 트래픽에는 아직 노출하지 않은 상태다.

## 운영 순서

`migrate`는 로컬 전용 schema migration만 실행한다. 나머지 장시간 명령은 로컬 개발 과정에서 별도로 실행한다.

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=migrate"
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=status"
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=backfill"
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=index"
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=status"
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=activate"
```

- `backfill`: leaf와 시장 심볼 단위로 복사하고 체크포인트를 즉시 저장한다.
- `index`: leaf별 HNSW를 `CREATE INDEX CONCURRENTLY`로 만들고 원본/사이드카 행 수를 비교한 뒤 `READY`로 전환한다.
- `activate`: 모든 단위가 `READY` 또는 이미 `ACTIVE`일 때만 전체를 `ACTIVE`로 바꾼다.
- `deactivate`: 장애 시 데이터를 지우지 않고 즉시 V2 신규 선택을 차단한다.

긴급 비활성화:

```powershell
.\gradlew.bat :weasel-batch:bootRun --args="--search.sidecar.command=deactivate"
```

비활성화해도 이미 접수되어 `chart_search_request.search_engine_id=v2`로 고정된 요청은 V1로 바뀌지 않는다. 활성화 전에는 장시간 적재와 실제 V2 검색 품질 검증을 별도 운영 증거로 남긴다.

## 브랜치 정책

- 이 구현과 `db/local-migration`은 `local` 또는 `experiment/search-v2*`에만 둔다.
- `develop` 변경은 `local`로 동기화한다.
- `local` 전체를 `develop`로 병합하지 않는다.
- V2 승격이 결정되면 `develop`에서 별도 `feature/promote-search-v2` 브랜치를 만들고 검토된 코드와 migration만 옮긴다.

## 버전별 기본 정책

| 항목 | V1 | V2 |
| --- | --- | --- |
| 후보 벡터 | 기존 4채널 `embedding` | 사이드카 `price_embedding` |
| 초기 window size | 기존 명시값 허용 | 자동 선택 |
| price/body/wick/volume/volatility | `.30/.30/.20/.15/.05` | `.50/.07/.07/.30/.06` |

사용자가 명시한 rerank weight와 0 값은 두 버전 모두 보존한다.

### Rerank 기본값의 소유권

로컬 V2에서 사용자가 가중치를 지정하지 않으면 Spring은 `rerank_weights`를 생략한다. 일부 항목만 지정하면 명시한 필드만 전달하며 0도 유지한다. 검색엔진이 누락 항목에 price_shape=0.50, volume_pattern=0.30, candle_shape=0.07, wick=0.07, volatility=0.06을 적용하고 실제 effective options와 hash를 반환한다. Spring은 이 체크포인트를 저장하여 results와 재시도에 그대로 사용하며 V2 기본값을 다시 계산하지 않는다. V1은 부분 지정의 누락 항목을 포함하여 기존 기본값을 유지한다. 이 로컬 전용 변경을 로컬 동기화 과정에서 배포 브랜치로 병합하지 않는다.
