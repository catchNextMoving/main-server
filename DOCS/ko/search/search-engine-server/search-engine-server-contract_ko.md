# 검색엔진 서버 연동 계약

이 문서는 검색엔진 서버가 메인서버와 연동할 때 참고할 요청/응답 계약을 정의한다.

현재 메인서버에는 검색엔진 서버 HTTP client와 request/response DTO 초안이 있다. 검색 job은 mock 결과를 만들지 않고 검색엔진 서버를 호출한 뒤 응답을 저장한다.

## 용어
```text
메인서버       Spring API 서버. 채팅, 파일 저장, DB 저장, SSE/polling 응답을 담당한다.
검색엔진 서버  차트 이미지 분석, feature 추출, prompt intent 추출, 후보 검색, 랭킹을 담당한다.
```

기존 문서의 `분석 서버`, `analysis server`, `Python data analysis server` 표현은 앞으로 `검색엔진 서버`로 부른다.

## 호출 방향
```text
Frontend -> Main Server -> Search Engine Server -> Main Server -> Frontend
```

프론트는 메인서버에 채팅 메시지, 검색 설정, 이미지를 보낸다. 메인서버는 사용자 권한, 파일 저장, 검색 요청 row 생성을 처리한 뒤 검색엔진 서버를 호출한다.

검색엔진 서버는 프론트와 직접 통신하지 않는다.

## 현재 메인서버 상태
구현됨:

```text
chat_thread / chat_message / chat_attachment 저장
chart_search_request 저장
chart_search_result_set 저장
ASSISTANT RUNNING 메시지 생성
검색엔진 서버 progressive 호출 job
chart_search_request.stage / input_pattern_json / search_context_json 저장
effective_search_options_json / effective_search_options_hash 체크포인트 저장
progressive 단계별 Idempotency-Key와 구조화 오류/Retry-After 처리
chart window feature fixed_window table
chart window feature multi_scale 저장 스키마 V12
chart window feature generation batch 초기 구현
SSE stream API
polling status API
ASSISTANT INPUT_PATTERN_READY/SUCCEEDED/FAILED 업데이트
```

현재 DB migration에는 기존 `chart_window_feature` 초안 테이블과 신규 pgvector embedding table이 함께 있다.

```text
기존 V4 초안:
- chart_window_feature.window_bars
- chart_window_feature.shape_feature_json
- chart_window_feature.event_summary_json

신규 fixed_window feature table:
- chart_window_feature_fixed_12.embedding vector(48)
- chart_window_feature_fixed_24.embedding vector(96)
- chart_window_feature_fixed_48.embedding vector(192)
- chart_window_feature_fixed_72.embedding vector(288)
- chart_window_feature_fixed_96.embedding vector(384)
- chart_window_feature_fixed_120.embedding vector(480)
- chart_window_feature_fixed_144.embedding vector(576)
- chart_window_feature_fixed_168.embedding vector(672)
- chart_window_feature_fixed_192.embedding vector(768)
- chart_window_feature_fixed_216.embedding vector(864)
- chart_window_feature_fixed_240.embedding vector(960)

fixed-window routing 정책:
- `5m`, `15m`, `30m`: Binance BTCUSDT/ETHUSDT의 SPOT, USD_M_FUTURES만, window size 144 이하
- `1h`, `4h`: window size 144 이하
- `1d`, `3d`, `1w`: window size 12/24/48/72/96/120/144/168/192/216/240
- 검색엔진은 interval/window size와 일치하는 고정 차원 table만 조회한다.
- interval_code list partition: 1h, 4h, 1d, 3d, 1w
- partition별 HNSW index
- metadata filter용 요약 컬럼

신규 multi_scale feature table:
- chart_window_feature_multi_scale.embedding vector(384)
- raw_window_size: 48, 72, 96, 120, 144
- embedding_resolution: 96
- interval_code -> raw_window_size 이중 list partition
- 25개 leaf partition별 vector_l2_ops HNSW index
- feature_version: chart-multi-scale-v1
- exchange, market_type, symbol 비정규화
- fixed_window와 동일한 거래량·변동성 summary metadata
- 별도 generateMultiScaleChartWindowFeaturesJob으로 사전 생성
- 120/144 축소 시 주요 고저점·반전·몸통·꼬리 구조 앵커 보존
```

미구현:

```text
feature generation 운영 검증
48개 이상 query의 fixed_window + multi_scale hybrid 검색과 공통 reranking
```

구현된 연동 코드:

```text
SearchEngineProperties
SearchEngineClient
SearchEngineSearchRequest
SearchEngineSearchResponse
SearchEngineResultsRequest
SearchEngineErrorResponse
SearchEngineRequestException
```

`ChartSearchJobService`는 `/input-pattern` 응답을 `chart_search_request.input_pattern_json`, `search_context_json`, `effective_search_options_json`, `effective_search_options_hash`와 assistant message contentJson에 먼저 저장하고 SSE를 발행한다. 이후 `/results` 응답을 `chart_search_request.query_feature_json`, `chart_search_result_set.summary_json`, `chart_search_result_set.results_json`, assistant message contentJson에 저장한다.
메인서버는 각 단계의 DB 저장 transaction 안에서 다음 검색엔진 호출용 plain DTO를 만들어 사용한다. 검색엔진 HTTP 호출은 detached JPA entity에 의존하지 않는다.

관련 코드:

```text
weasel-api/src/main/kotlin/wcwdfu/weasel/search/service/ChartSearchJobLauncher.kt
weasel-api/src/main/kotlin/wcwdfu/weasel/search/service/ChartSearchJobService.kt
weasel-core/src/main/kotlin/wcwdfu/weasel/search/domain/ChartSearchRequest.kt
weasel-core/src/main/kotlin/wcwdfu/weasel/search/domain/ChartSearchResultSet.kt
```

## 메인서버 -> 검색엔진 서버
현재 progressive 검색의 기본 호출 순서는 다음과 같다.

```text
1. 단계별 Idempotency-Key와 함께 POST /api/v1/searches/input-pattern
2. input_pattern / search_context / effective options와 hash 저장
3. RUNNING + INPUT_PATTERN_READY SSE 발행
4. 저장한 effective options와 단계별 Idempotency-Key로 POST /api/v1/searches/results
5. result_set 저장
6. SUCCEEDED + COMPLETED SSE 발행
```

### 이용 등급 전달
메인서버는 `/input-pattern`의 multipart `request` JSON part와 `/results` JSON body에 최상위 `account_tier`를 보낸다. 호환용 통합 `/api/v1/searches`도 같은 입력 DTO를 사용한다.

| 값 | 검색엔진에서 허용하는 범위 |
| --- | --- |
| `FREE` | 기본 검색 및 기본 자연어 처리 |
| `PAID` | 기본 기능에 더해 외부 AI 호출 및 복잡한 자연어 검색 조건 허용 |

`PAID`는 외부 AI 호출 허용을 의미하며 매번 호출해야 한다는 의미는 아니다. 별도 기능 권한 필드나 요금제 코드는 전달하지 않는다.

메인서버 구현:
- [계정 이용 등급](../../user/account_ko.md#이용-등급)을 검색 접수 시 결정하고 DB에 저장한다.
- 두 단계 호출과 자동 재시도는 저장된 동일 등급을 전달한다. 구독 상태 변경은 새로운 검색부터 반영한다.
- 등급은 사용자 입력이나 검색엔진 응답에서 가져오지 않는다. 검색 옵션과 별도 필드이므로 기존 `effective_search_options_hash` 계산 계약은 유지한다.

검색엔진 측 적용 계약:
- 신뢰할 수 있는 메인서버 요청의 최상위 필드만 권한 판단에 사용한다. 프롬프트, `search_options`, `search_context`의 값으로 권한을 높이지 않는다.
- 필드 누락은 기존 호출과의 호환을 위해 `FREE`로 처리한다. 명시적인 `null`, 알 수 없는 값, 소문자 값은 잘못된 요청으로 거절한다.
- 유료 기능은 `PAID`일 때만 허용한다. 무료 계정이 요청한 유료 전용 조건을 조용히 무시하지 말고 기존 구조화 오류 계약으로 처리한다.
- 단계 간 전달과 멱등성·캐시 검증에서 등급을 보존하고, 같은 요청 식별자의 등급 불일치를 거절한다. 무료 요청에 유료 처리 결과가 재사용되지 않도록 한다.
- 검색 결과 응답 DTO에 등급을 추가할 필요는 없다. 메인서버의 사용자 조회 응답에는 별도로 `accountTier`가 있다.

검색엔진 수신 DTO의 필드 지원과 위 처리를 먼저 배포한 뒤 메인서버 전송 변경을 배포한다. 검색엔진 구현과 실제 연동 검증은 검색엔진 프로젝트에서 수행한다.

### 검색엔진 ID 전달

메인서버는 검색 접수 시 registry에서 확정하여 저장한 엔진 ID를 `/input-pattern` multipart JSON과 `/results` JSON의 최상위 `search_pipeline_version`으로 전달한다. wire 필드명은 기존 계약 호환을 위해 유지한다.

`v1`은 기본 엔진 ID다. 다른 ID의 구체적인 후보 조회, 점수 정책, artifact 계약은 해당 엔진의 배포 또는 로컬 실험 문서가 소유한다. 공통 계약은 특정 실험 ID를 열거하거나 물리 테이블을 가정하지 않는다.

필드가 없는 기존 요청은 `v1`로 처리한다. 요청별 값이므로 프로세스 전역 환경 변수로 한 엔진만 선택하면 안 된다. `/input-pattern`이 만든 `search_context`와 저장된 effective options를 `/results`에서 복원할 때도 최초 엔진 ID를 보존하고, 다른 엔진의 체크포인트나 멱등 결과를 재사용하지 않는다.

공통 registry, 선택 권한, artifact 준비 상태는 [검색엔진 플랫폼](../search-engine-platform_ko.md)을 따른다.

### Endpoint
#### Progressive input pattern
```http
POST /api/v1/searches/input-pattern
Content-Type: multipart/form-data
Idempotency-Key: chart-search:{requestId}:input-pattern
```

multipart parts:

```text
request application/json
image   image/jpeg | image/png
```

응답은 `status = ok`일 때 `input_pattern`과 `search_context`를 반드시 포함해야 한다. V2 응답에서는 `effective_search_options`와 `effective_search_options_hash`도 함께 반환하며 최상위 hash는 `search_context.effectiveSearchOptionsHash`와 같아야 한다. 메인서버는 이 계약이 깨지면 `/results`를 호출하지 않는다.

`input_pattern.extractionMethod`는 정상적으로 패턴을 생성한 응답에서 채운다. 허용값은 `database`, `database_with_image_tail`, `image_fallback`이다. 이전 저장 데이터와 `needs_clarification`·추출 실패 응답에서는 이 필드 또는 `input_pattern` 자체가 없을 수 있다. `search_context.querySource`는 `/results` 호출에 필요한 기존 내부 필드이므로 유지하며, 값은 각각 `db_ohlcv`, `db_ohlcv_with_image_tail`, `image_extracted`를 사용한다.

```json
{
  "status": "ok",
  "request_id": "100",
  "input_pattern": {},
  "search_context": {
    "featureVersion": "chart-window-v1",
    "contextSchemaVersion": "search-context-v1",
    "effectiveSearchOptionsHash": "canonical-sha256"
  },
  "effective_search_options": {
    "search_profile": "fixed_window",
    "top_k": 20
  },
  "effective_search_options_hash": "canonical-sha256",
  "warnings": [],
  "missing_fields": []
}
```

#### Progressive results
```http
POST /api/v1/searches/results
Content-Type: application/json
Idempotency-Key: chart-search:{requestId}:results
```

request body:

```json
{
  "request_id": "100",
  "account_tier": "FREE",
  "input_pattern": {},
  "search_context": {},
  "search_options": {}
}
```

`search_context`는 `/input-pattern` 응답 값을 그대로 전달한다. `search_options`도 최초 사용자 요청을 다시 계산하지 않고 DB에 저장한 `effective_search_options`를 그대로 전달한다. 응답은 `status = ok`일 때 `result_set`을 반드시 포함해야 한다.

```json
{
  "status": "ok",
  "request_id": "100",
  "result_set": {
    "status": "succeeded",
    "resultCount": 20,
    "chartPreviewLimit": 4,
    "results": []
  },
  "warnings": [],
  "missing_fields": []
}
```

#### Backward-compatible combined endpoint
```http
POST /api/v1/searches
Content-Type: multipart/form-data
```

기존 통합 endpoint는 호환용으로 유지한다. progressive UX에서는 기본적으로 `/input-pattern`, `/results`를 사용한다.

검색엔진 서버의 실제 base URL과 timeout은 메인서버 실행 환경의 Spring 설정값으로 주입한다. 연결 수립 제한과 응답 대기 제한은 서로 다른 설정으로 관리한다.

| Spring 설정 | 환경변수 | 기본값 | 용도 |
| --- | --- | --- | --- |
| `app.search-engine.base-url` | local: `SEARCH_ENGINE_LOCAL_BASE_URL`, prod: `SEARCH_ENGINE_BASE_URL`, test: `SEARCH_ENGINE_TEST_BASE_URL` | test만 `http://localhost:8000` | 검색엔진 base URL |
| `app.search-engine.connect-timeout-seconds` | `SEARCH_ENGINE_CONNECT_TIMEOUT_SECONDS` | `5`초 | DNS 조회와 TCP 연결 수립을 포함한 연결 단계 제한 |
| `app.search-engine.timeout-seconds` | `SEARCH_ENGINE_TIMEOUT_SECONDS` | test만 `30`초 | 연결 후 검색엔진 응답을 기다리는 read timeout |

timeout 값은 모두 초 단위 양의 정수여야 하며, `0` 이하는 애플리케이션 시작 시 거부한다. 환경별 예시는 다음과 같다.

```dotenv
# local
SEARCH_ENGINE_LOCAL_BASE_URL=http://127.0.0.1:8000
SEARCH_ENGINE_CONNECT_TIMEOUT_SECONDS=5
SEARCH_ENGINE_TIMEOUT_SECONDS=60

# prod
SEARCH_ENGINE_BASE_URL=http://search-engine.internal:8000
SEARCH_ENGINE_CONNECT_TIMEOUT_SECONDS=5
SEARCH_ENGINE_TIMEOUT_SECONDS=60

# test (모두 생략 가능하며 아래 값이 기본값)
SEARCH_ENGINE_TEST_BASE_URL=http://localhost:8000
SEARCH_ENGINE_CONNECT_TIMEOUT_SECONDS=5
SEARCH_ENGINE_TIMEOUT_SECONDS=30
```

### Multipart Parts
```text
request application/json
image   image/jpeg | image/png
```

`request`는 검색 메타데이터와 검색 설정을 담는다. `image`는 검색 대상 차트 이미지다.

메인서버의 현재 전송 형식:

```text
request part:
  Content-Disposition: form-data; name="request"
  Content-Type: application/json
  filename 없음

image part:
  Content-Disposition: form-data; name="image"; filename="{analysis reference filename}"
  Content-Type: image/jpeg | image/png
```

검색엔진 서버는 `request`를 multipart의 JSON part로 받아 `AnalysisSearchRequest`에 매핑해야 한다. 레거시 호환을 위해 문자열 form field도 추가로 받을 수 있지만, 메인 계약은 JSON part다.

메인서버의 `SearchEngineClient`는 검색엔진 서버 multipart 호환성을 위해 `SimpleClientHttpRequestFactory`를 사용한다. `JdkClientHttpRequestFactory`는 로컬 FastAPI/uvicorn 검색엔진 서버와의 multipart 요청에서 400 응답을 유발하는 호환 문제가 확인됐으므로, 재변경 시 실제 검색엔진 서버를 띄운 통합 smoke test를 먼저 통과해야 한다.

현재 메인서버는 업로드 이미지를 저장할 때 `display.jpg`와 `preview.jpg` 변형을 만들고, 첫 번째 검색 이미지에 대해 검색엔진 입력용 고품질 `analysis` 임시 이미지를 별도로 만든다. `/input-pattern` multipart `image` part에는 `chart_search_request.analysis_image_json`이 가리키는 `analysis` 이미지를 우선 전송한다. `analysis` 참조가 없거나 이미 삭제된 경우에만 기존 `display` 변형을 fallback으로 사용한다. `analysis` 임시 이미지는 검색 job이 더 이상 이미지를 필요로 하지 않으면 best-effort로 삭제한다.

방향 정규화가 필요 없고 분석 제한 내인 정상 JPEG/PNG는 원본 바이트를 그대로 저장·전송한다. PNG는 `analysis.png` / `image/png`, JPEG와 변환 이미지는 `analysis.jpg` / `image/jpeg`를 사용한다. 검색엔진은 파일명을 JPEG로 가정하지 않고 두 MIME을 처리해야 한다. 저장 이후 HTTP 재시도에서도 재인코딩하지 않는다. 방향 변환·제한 초과·기존 참조·임시 파일 정리의 세부 기준은 [분석 이미지 바이트 정책](../../image/image-input-policy_ko.md#분석-이미지-바이트-정책)을 따른다.

### Request JSON
```json
{
  "request_id": "100",
  "account_tier": "FREE",
  "thread_id": "10",
  "user_message_id": "20",
  "image_ref": "30",
  "prompt_text": "Find historically similar chart windows.",
  "symbol": null,
  "interval": null,
  "date_range": null,
  "search_options": {
    "search_profile": "fixed_window",
    "distance_metric": "l2",
    "top_k": 20,
    "filters": {
      "market_types": [],
      "timeframe_mode": "EXACT_TIMEFRAME",
      "symbol_mode": "ANY_SYMBOL",
      "asset_scope": "ANY_ASSET_CLASS",
      "instrument_type_scope": "ANY",
      "product_form_scope": "ANY",
      "start_time_from": null,
      "end_time_to": null,
      "exclude_symbols": [],
      "min_avg_quote_volume": null,
      "min_max_quote_volume": null,
      "min_total_quote_volume": null,
      "min_volume_spike_ratio": null
    },
    "rerank_weights": {
      "price_shape": 0.3,
      "candle_shape": 0.3,
      "wick": 0.2,
      "volume_pattern": 0.15,
      "volatility": 0.05
    }
  }
}
```

### Request Fields
```text
request_id       chart_search_request.id
thread_id        chat_thread.id
user_message_id  USER chat_message.id
image_ref        chat_attachment.id
prompt_text      user prompt text or null
symbol           known symbol or null
interval         known candle interval or null
date_range       known query date range or null
sourceChart      optional metadata for the input chart
search_options   search profile, filters, ranking weights
```

회원 요청의 `contentJson.sourceChart`에 원본 차트 정보가 있으면 `symbol`, `exchange`, `interval`, `instrumentType`, `productForm` 등을 같은 객체에 담아 보낸다. `sourceType`, `assetClass`, `visibleTimeTicks`, `dateRangeIsInferred`가 미지정이면 검색 서버가 기본값을 적용할 수 있도록 해당 키를 생략한다. 거래소를 모르면 임의로 채우지 않는다. `search_options.filters.market_types`는 검색 후보 시장을 제한하는 조건이며 빈 배열이면 제한이 없다.

`search_options.window_size`는 프론트/사용자가 명시한 경우에만 전달한다. 메인서버가 임의 기본값을 채워 보내면 검색엔진 서버의 `needs_clarification` 판단을 우회할 수 있으므로, 생략된 값은 검색엔진 서버가 검증 단계에서 직접 처리한다.

### Search Scope Filters
프론트의 검색 환경설정은 메인서버 DB에 저장될 뿐 아니라 검색엔진 서버 요청에도 반드시 전달한다. 검색엔진 서버는 아래 필드를 후보군 제한 조건으로 사용해야 한다.

```text
search_options.filters.timeframe_mode
- EXACT_TIMEFRAME: query 차트와 완전히 동일한 interval만 검색한다.
- SAME_TIME_UNIT: query 차트와 같은 시간 단위만 검색한다. 예: hour 계열은 hour 계열끼리, day 계열은 day 계열끼리 검색한다.
- ANY_TIMEFRAME: interval을 제한하지 않는다.

search_options.filters.symbol_mode
- SAME_SYMBOL_ONLY: query 차트에서 식별한 symbol과 같은 symbol만 검색한다.
- ANY_SYMBOL: symbol을 제한하지 않는다.

search_options.filters.asset_scope
- SAME_ASSET_CLASS: query 차트와 같은 자산군 안에서만 검색한다.
- ANY_ASSET_CLASS: 자산군을 제한하지 않는다.

search_options.filters.instrument_type_scope
- SAME_INSTRUMENT_TYPE: query 차트와 정확히 같은 상품 유형(common_stock, spot_pair 등)만 검색한다.
- ANY: 상품 유형을 제한하지 않는다.

search_options.filters.product_form_scope
- SAME_PRODUCT_FORM: query 차트와 같은 상위 상품 형태(cash 또는 derivative)만 검색한다.
- ANY: 현물·파생 형태를 제한하지 않는다.
```

`SAME_SYMBOL_ONLY`, `SAME_ASSET_CLASS`, `SAME_INSTRUMENT_TYPE`, `SAME_PRODUCT_FORM`, `EXACT_TIMEFRAME`, `SAME_TIME_UNIT`을 적용하려면 검색엔진 서버가 대응 기준 metadata를 식별해야 한다. 식별하지 못하면 무시하고 전체 검색으로 넓히지 말고 `needs_clarification` 또는 대응 errorCode를 반환한다. 반대로 대응 범위가 `ANY`이면 metadata 누락만으로 검색을 막지 않는다.

### Search Preferences
```json
{
  "search_profile": "fixed_window",
  "window_size": 48,
  "distance_metric": "l2",
  "top_k": 20
}
```

`window_size`는 optional이다. 현재 프론트 계약에는 별도 `window_size` 입력이 없으므로 메인서버 요청에서 기본적으로 생략된다.

허용값:

```text
timeframeMode:
- ANY_TIMEFRAME
- EXACT_TIMEFRAME
- SAME_TIME_UNIT

search_profile:
- fixed_window

symbolMode:
- ANY_SYMBOL
- SAME_SYMBOL_ONLY

assetScope:
- SAME_ASSET_CLASS
- ANY_ASSET_CLASS

instrumentTypeScope:
- SAME_INSTRUMENT_TYPE
- ANY

productFormScope:
- SAME_PRODUCT_FORM
- ANY
```

메인서버는 현재 위 값들을 `chart_search_request`의 개별 컬럼과 `search_settings_json`에 저장한다.
프론트 요청에서 `searchProfile`이 생략되면 메인서버는 `fixed_window`를 기본값으로 저장하고 검색엔진 서버에는 `search_options.search_profile = "fixed_window"`를 보낸다. 현재 메인서버는 `fixed_window`만 지원하며, `multi_scale` 같은 미지원 값은 검색 job 생성 전에 `CHAT_SEARCH_INVALID_PREFERENCE`로 거절한다.

후속 검색 계약은 `search_profile = auto`를 기본으로 하고, 검색엔진이 감지한 캔들 수가 48 미만이면 fixed-window만, 48 이상이면 fixed-window와 multi-scale을 함께 검색하는 것으로 확정한다. hybrid 결과는 두 검색 결과를 합친 뒤 동일 후보를 제거하고 공통 reranking을 적용해야 하며, 서로 다른 embedding 공간의 원본 distance를 직접 비교하지 않는다. 응답은 실제 적용된 검색 경로를 `applied_search_profiles`로 내려주는 방향을 사용한다. 이 자동 routing 계약과 구현은 아직 현재 메인서버 허용값에 반영되지 않았다.

## 검색엔진 서버 -> 메인서버
### Success Response
```http
HTTP/1.1 200 OK
Content-Type: application/json
```

```json
{
  "status": "ok",
  "request_id": "100",
  "search_profile": "fixed_window",
  "query_source": "db_ohlcv",
  "query": {
    "symbol": "BTCUSDT",
    "interval": "1h",
    "range_start": "2026-01-01T00:00:00Z",
    "range_end": "2026-01-02T16:00:00Z",
    "detected_candle_count": 40,
    "search_profile": "fixed_window",
    "window_size": 48,
    "distance_metric": "l2",
    "feature_version": "chart-window-v1"
  },
  "search_options": {
    "search_profile": "fixed_window",
    "interval": "1h",
    "window_size": 48,
    "distance_metric": "l2",
    "top_k": 1500,
    "filters": {
      "min_max_quote_volume": 10000000000,
      "timeframe_mode": "EXACT_TIMEFRAME",
      "symbol_mode": "SAME_SYMBOL_ONLY",
      "asset_scope": "SAME_ASSET_CLASS",
      "instrument_type_scope": "SAME_INSTRUMENT_TYPE",
      "product_form_scope": "SAME_PRODUCT_FORM"
    },
    "rerank_weights": {
      "price_shape": 0.3,
      "candle_shape": 0.25,
      "wick": 0.15,
      "volume_pattern": 0.05,
      "volatility": 0.05
    }
  },
  "warnings": [],
  "missing_fields": [],
  "results": [
    {
      "rank": 1,
      "similarityScore": 0.87,
      "candidateListing": {
        "listingId": "binance-perp-ethusdt",
        "symbol": "ETHUSDT",
        "displayName": "ETH/USDT Perp",
        "assetClass": "crypto",
        "exchange": "BINANCE",
        "marketType": "USD_M_FUTURES",
        "instrumentType": "perpetual_future",
        "productForm": "derivative",
        "dataProvider": "binance",
        "currency": "USDT"
      },
      "chartTarget": {
        "listingId": "binance-perp-ethusdt",
        "timeframe": "1h",
        "startTime": 1709251200,
        "endTime": 1709942400,
        "highlightStartTime": 1709251200,
        "highlightEndTime": 1709942400
      },
      "interval": "1h",
      "start_time": "2024-03-01T00:00:00Z",
      "end_time": "2024-03-09T00:00:00Z",
      "window": {
        "search_profile": "fixed_window",
        "window_size": 48
      },
      "distance": 0.184,
      "score": 0.87,
      "scores": {
        "total": 0.87,
        "priceShape": 0.91,
        "candleShape": 0.84,
        "wick": 0.78,
        "volatility": 0.66,
        "volumePattern": 0.52,
        "relativeTurningPoint": 0.88,
        "timeScalePenalty": 0.12
      },
      "metadata": {
        "marketType": "crypto",
        "priceChangePct": 12.4,
        "volatility": 0.038,
        "avgQuoteVolume": 18000000000,
        "maxQuoteVolume": 44000000000,
        "totalQuoteVolume": 3450000000000,
        "volumeSpikeRatio": 2.7,
        "volumeTrendSlope": 0.18,
        "featureVersion": "embedding_v1"
      },
      "chartDataRef": "ohlcv:ETHUSDT:1h:2024-03-01T00:00:00Z:2024-03-09T00:00:00Z",
      "explanation": "Price shape and relative turning points are similar after time-scale normalization."
    }
  ]
}
```

### Response Fields
```text
status         ok | needs_clarification | invalid_request | not_found | failed
request_id      search request id
search_profile  fixed_window
query_source    db_ohlcv | image_extracted
query          검색에 사용한 query chart 정보
search_options  applied SearchOption
warnings        {code,message?} warning object list; message는 optional 진단 정보
missing_fields  needs_clarification용 표준 code list
results        candidateListing과 chartTarget을 포함하는 유사 구간 결과 목록
```

`candidateListing`은 검색 카탈로그에서 선택된 후보이며 `sourceChart`와 분리한다. `candidateListing.listingId`와 `chartTarget.listingId`가 다르면 메인서버는 결과를 저장하지 않는다. 레거시 `result.market` 객체는 사용하지 않는다.

메인서버 저장 위치:

```text
query/search_options/warnings/missing_fields -> chart_search_request.query_feature_json
summary-like top-level fields              -> chart_search_result_set.summary_json
results                                    -> chart_search_result_set.results_json
```

## Results 계약
`results[]`는 `score` 내림차순으로 정렬한다.

필수 필드:

```text
rank
symbol
interval
start_time
end_time
window.search_profile
distance
score
scores.total
metadata.featureVersion
chartDataRef
```

시간 값은 ISO-8601 문자열이다.

프론트는 `chartTarget`으로 차트 상세 화면에 이동한다.

```text
/charts?listingId={listingId}&timeframe={timeframe}&startTime={startTime}&endTime={endTime}&highlightStartTime={highlightStartTime}&highlightEndTime={highlightEndTime}
```

`chartPreviewLimit`는 기본 4다. 프론트는 `results[0..3]`을 차트 카드로 보여주고 나머지는 접힌 목록 또는 텍스트 목록으로 보여준다.

## Error Response
검색엔진 서버가 progressive 요청을 완료할 수 없으면 4xx 또는 5xx와 함께 내부 machine code와 진단 메시지를 반환한다.

```json
{
  "status": "error",
  "error": {
    "code": "IDEMPOTENCY_STORE_UNAVAILABLE",
    "message": "The search idempotency store is unavailable."
  }
}
```

검색엔진 서버의 내부 code는 Spring에서 아래 6개 공개 도메인 코드 중 하나로 변환한다.

```text
SEARCH_ENGINE_UNAVAILABLE
SEARCH_ENGINE_TIMEOUT
IMAGE_ANALYSIS_FAILED
PATTERN_EXTRACTION_FAILED
INVALID_REQUEST
UNKNOWN_SEARCH_ERROR
```

현재 메인서버는 실패 시 공개 코드를 `chart_search_request.error_code`와 ASSISTANT `contentJson.errorCode`에 저장한다. 원본 machine code와 진단 메시지는 내부 장애 분석에만 사용하며 사용자 응답에는 노출하지 않는다. 위 6개 검색엔진 오류와 별도로 메인서버 실행기 대기열 포화는 `SEARCH_CAPACITY_EXCEEDED`를 저장·전달한다. 검색엔진 서버가 `needs_clarification`을 반환하면 `chart_search_request.status = NEEDS_INPUT`과 ASSISTANT `contentJson.status = NEEDS_INPUT`으로 매핑한다.

`status=failed` 또는 `status=invalid_request` 응답의 warning code 매핑은 다음과 같다.

| 내부 warning code | 공개 오류 코드 |
| --- | --- |
| `candidate_search_failed`, `market_data_lookup_failed`, `market_symbol_lookup_failed`, terminal `search_intent_interpretation_failed` | `SEARCH_ENGINE_UNAVAILABLE` |
| `image_validation_failed`, terminal `low_image_quality`, `metadata_extraction_failed` | `IMAGE_ANALYSIS_FAILED` |
| `image_candle_extraction_failed`, terminal `image_tail_patch_failed` | `PATTERN_EXTRACTION_FAILED` |
| `invalid_search_option`, terminal `unsupported_symbol`, `status=invalid_request` | `INVALID_REQUEST` |
| `ranking_failed`, 미확인 warning code | `UNKNOWN_SEARCH_ERROR` |

warning이 전체 응답을 실패로 만들지 않는 경우에는 공개 오류로 승격하지 않는다. 현재 비종결 warning은 `image_replacement_required`, `low_image_quality`, `missing_chart_metadata`, `low_metadata_confidence`, `db_ohlcv_not_found`, `db_ohlcv_partial_coverage`, `db_ohlcv_recent_lag`, `image_tail_patched`, `image_tail_patch_failed`, `image_extracted_fallback`, `image_candle_extraction_failed`, `partial_date_range`, `low_candidate_count`, `feature_table_not_found`, `development_adapter`, `search_intent_interpretation_failed`, `low_search_intent_confidence`, `unsupported_search_intent`, `account_tier_restricted`이며 기존 `NEEDS_INPUT`, fallback, 정상 warning 또는 0건 결과 계약을 유지한다.

Progressive HTTP 오류는 `IDEMPOTENCY_STORE_UNAVAILABLE -> SEARCH_ENGINE_UNAVAILABLE`, 재시도 소진 후 `REQUEST_IN_PROGRESS -> SEARCH_ENGINE_TIMEOUT`으로 변환한다. 멱등성 key, account tier context, checkpoint version/options 불일치 같은 알려진 서버 간 계약 위반과 새로운 미확인 machine code는 사용자 입력 오류로 오인하지 않고 `UNKNOWN_SEARCH_ERROR`로 유지한다.

캔들 구조를 인식하지 못한 이미지의 재첨부 계약은 통합 검색과 `/searches/input-pattern` 모두 HTTP 200 `status=needs_clarification`, `warnings[].code=image_replacement_required`, `missing_fields=["image"]`이다. warning message가 있어도 optional 진단 정보일 뿐 사용자 표시 계약이 아니다. 메인서버는 `/results`를 호출하거나 같은 검색을 재시도하지 않고 `NEEDS_INPUT` / `IMAGE_REPLACEMENT_REQUIRED`로 종료한다. ASSISTANT `contentJson`에는 `{code}` warning 객체와 `missingFields=["image"]`만 전달하고 사용자용 `message`/`errorMessage`는 전달하지 않으며 `inputPattern`, `resultSet`은 null로 둔다. 일반 실패 코드 변환은 적용하지 않는다. 거절된 검색 이미지의 저장 파일은 삭제하고, 삭제 실패는 검색 재시도와 별도로 주기적 정리에서 재처리한다. 상세 보관 정책은 [이미지 입력 정책](../../image/image-input-policy_ko.md)을 따른다.

메인서버에서 검색엔진 HTTP 호출 자체가 실패하면 다음처럼 공개 코드를 구분한다.

```text
연결 거부, DNS 실패, 라우팅 실패, connect timeout -> SEARCH_ENGINE_UNAVAILABLE
연결 완료 후 read timeout                         -> SEARCH_ENGINE_TIMEOUT
```

사용자 응답에는 내부 호스트, 네트워크 주소, raw exception 메시지를 포함하지 않는다. 비동기 작업의 원인 exception은 `searchRequestId`, 정규화된 공개 `errorCode`, stack trace와 함께 서버 로그에 남기되 prompt, 이미지 내용, 인증정보나 내부 secret을 별도 로그 필드로 기록하지 않는다. 검색엔진의 HTTP 400/422, 5xx 및 구조화된 machine code 매핑은 위 공개 오류 코드 계약을 따른다.

## 메타데이터 확인 규칙
아래 경우는 검색엔진 서버가 정상 검색 대신 확인 필요 에러를 반환할 수 있다.

```text
EXACT_TIMEFRAME + timeframe unknown -> TIMEFRAME_REQUIRED
SAME_TIME_UNIT + time unit unknown  -> TIME_UNIT_REQUIRED
SAME_SYMBOL_ONLY + symbol unknown   -> SYMBOL_REQUIRED
chart region not detected           -> CHART_REGION_NOT_DETECTED
metadata conflict                   -> METADATA_CONFLICT
```

검색엔진 서버가 구조화된 `needs_clarification` 응답을 반환하면 메인서버가 `NEEDS_INPUT`으로 저장한다. 일반 메타데이터 부족은 `errorCode=SEARCH_NEEDS_INPUT`, `warnings[].code=missing_chart_metadata`로 공개한다. 혼합 배포 중 구형 검색엔진이 보내는 필드별 `missing_*` warning code도 `missing_chart_metadata`로 흡수한다. `missing_fields`는 `symbol`, `timeframe`, `asset_class`, `instrument_type`, `product_form`, `image`만 허용하며 기존 `interval`, camelCase 분류 필드, `date_range`는 표준 code로 정규화한다. 알 수 없는 값은 사용자에게 그대로 노출하지 않고 계약 위반으로 처리한다. Progressive HTTP 오류는 `{"status":"error","error":{"code":"...","message":"..."}}`를 파싱하고, 내부 machine code를 공개 도메인 코드로 변환한다. `REQUEST_IN_PROGRESS`와 `IDEMPOTENCY_STORE_UNAVAILABLE`만 `Retry-After`를 따라 동일 key로 최초 호출 포함 최대 3회 시도한다. 통신 결과를 알 수 없는 연결 오류도 동일 key로 제한적으로 재호출한다. key 재사용, feature/context/options 불일치, 일반 검색 서버 5xx는 자동 재실행하지 않는다.

## 비기능 요구사항
```text
idempotency: progressive 단계별 Idempotency-Key와 별도 Redis를 사용하며 같은 key/payload 재호출은 완료 응답을 재사용한다.
connect timeout: 메인서버 기본값은 5초다.
read timeout: 운영 환경에서는 60초를 권장한다.
result limit: resultLimit보다 많은 결과를 반환하지 않는다.
payload size: MVP에서는 최대 30개 결과를 resultSet에 직접 담는다.
compatibility: 응답 JSON 필드는 이 문서의 계약에 맞춰 고정한다. 계약 변경 시 문서와 DTO를 함께 변경한다.
```

## 구현 순서 제안
1. 실제 검색 기능이 chat/SSE/polling까지 end-to-end로 동작하는 회귀 테스트를 유지한다.
2. Python V2와 idempotency 필수 flag를 순서대로 활성화한 통합 smoke test를 유지한다.
3. chart_window_feature_fixed_* batch generation을 운영 데이터 범위로 검증한다.
4. 필요하면 레거시 `request` form string도 호환 입력으로 유지하되, 메인 계약은 JSON part로 둔다.
