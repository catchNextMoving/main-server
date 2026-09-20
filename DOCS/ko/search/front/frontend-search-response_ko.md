# 프론트 검색 결과 계약

이 문서는 프론트엔드가 Spring API 서버와 연동할 때 참고하는 차트 이미지 검색 계약이다.

검색엔진 서버는 내부 서비스다. 프론트엔드는 검색엔진 서버를 직접 호출하지 않고 Spring 채팅 API, SSE, polling API만 사용한다.

## 검색 요청

첫 메시지:

```text
POST /api/v1/chat/threads
Content-Type: multipart/form-data
```

기존 thread 메시지:

```text
POST /api/v1/chat/threads/{threadId}/messages
Content-Type: multipart/form-data
```

multipart fields:

```text
content      optional string
contentJson  optional application/json part
images       required file[] for search
```

검색은 이미지가 있어야 시작된다. `content`는 사용자의 자연어 설명이며 생략할 수 있다.

### contentJson

```json
{
  "resultLimit": 20,
  "resultOffset": 0,
  "searchPreferences": {
    "searchProfile": "fixed_window",
    "timeframeMode": "ANY_TIMEFRAME",
    "symbolMode": "ANY_SYMBOL",
    "assetScope": "ANY_ASSET_CLASS",
    "instrumentTypeScope": "ANY",
    "productFormScope": "ANY"
  }
}
```

허용값:

```text
resultLimit: 10 | 20 | 30
resultOffset: 0 이상 정수
searchProfile: fixed_window
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: SAME_ASSET_CLASS | ANY_ASSET_CLASS
instrumentTypeScope: SAME_INSTRUMENT_TYPE | ANY
productFormScope: SAME_PRODUCT_FORM | ANY
```

일반 사용자의 현물/선물 동일 설정은 `productFormScope`에 연결한다. `instrumentTypeScope`는 `common_stock`, `spot_pair` 같은 정확한 상품 유형 동일 조건에만 사용한다.

MVP 검색 프로필은 `fixed_window`만 지원한다. 프론트가 `searchProfile`을 보내는 경우 `fixed_window`만 허용된다.
`searchProfile`을 생략하면 Spring API가 `fixed_window`를 기본값으로 저장한다. 지원하지 않는 값은 검색 job 생성 전에 `CHAT_SEARCH_INVALID_PREFERENCE`로 거절된다.

## 업데이트 경로

SSE가 메인 업데이트 경로다.

```text
GET /api/v1/chart-search/stream?threadId={threadId}
Accept: text/event-stream
```

event name:

```text
chart-search
```

event data:

```json
{
  "requestId": 100,
  "threadId": 10,
  "userMessageId": 101,
  "assistantMessageId": 102,
  "status": "SUCCEEDED",
  "stage": "COMPLETED",
  "assistantContentJson": {},
  "completedAt": 1770000012
}
```

`assistantMessageId`로 기존 assistant 메시지를 갱신한다. `assistantContentJson`은 assistant 메시지의 `contentJson`과 같은 구조다.

Polling은 새로고침 또는 SSE 복구용 fallback이다.

```text
GET /api/v1/chart-search/requests/{requestId}
```

## Assistant contentJson

검색 중:

```json
{
  "requestId": 100,
  "status": "RUNNING",
  "stage": "ANALYZING_IMAGE",
  "message": "Searching similar historical chart windows.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": null,
  "resultSet": null
}
```

입력 패턴 준비 완료:

```json
{
  "requestId": 100,
  "status": "RUNNING",
  "stage": "INPUT_PATTERN_READY",
  "message": "Input chart pattern is ready. Searching similar historical chart windows.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": {
    "assetClass": "crypto",
    "market": "BINANCE_USDT_FUTURES",
    "symbol": "BTCUSDT",
    "exchange": "BINANCE",
    "timeframe": "1h",
    "instrumentType": "perpetual_future",
    "productForm": "derivative",
    "dataProvider": "binance",
    "pointCount": 48,
    "extractionConfidence": 1.0,
    "extractionMethod": "database_with_image_tail",
    "points": [
      { "x": 0, "y": 0.0 },
      { "x": 1, "y": 0.04 }
    ]
  },
  "resultSet": null
}
```

`inputPattern.extractionMethod`는 입력 패턴을 만든 데이터 출처를 나타낸다.

- `database`: DB 원본 OHLCV 데이터 기반
- `database_with_image_tail`: DB OHLCV 데이터에 이미지에서 추출한 최근 누락 구간을 보강
- `image_fallback`: DB 범위가 충분하지 않아 이미지 인식으로 생성

이전 검색 데이터에는 이 필드가 없을 수 있으므로 프론트는 `null` 또는 필드 누락을 허용한다.
내부 검색용 `searchContext.querySource`는 `/results` 호출에 계속 사용되며 `extractionMethod`로 대체하지 않는다.
대응 값은 각각 `db_ohlcv`, `db_ohlcv_with_image_tail`, `image_extracted`다.

검색 완료:

```json
{
  "requestId": 100,
  "status": "SUCCEEDED",
  "stage": "COMPLETED",
  "message": "Found 2 similar historical chart windows.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": {
    "assetClass": "crypto",
    "symbol": "BTCUSDT",
    "timeframe": "1h",
    "instrumentType": "perpetual_future",
    "productForm": "derivative",
    "pointCount": 48,
    "extractionConfidence": 1.0,
    "extractionMethod": "database_with_image_tail",
    "points": [
      { "x": 0, "y": 0.0 },
      { "x": 1, "y": 0.04 }
    ]
  },
  "resultSet": {
    "status": "ok",
    "searchProfile": "fixed_window",
    "querySource": "image_extracted",
    "resultCount": 2,
    "chartPreviewLimit": 4,
    "warnings": [],
    "missingFields": [],
    "query": {
      "symbol": "GUAUSDT",
      "interval": "1d",
      "rangeStart": "2026-04-12T00:00:00Z",
      "rangeEnd": "2026-06-20T00:00:00Z",
      "detectedCandleCount": 48,
      "searchProfile": "fixed_window",
      "windowSize": 48,
      "distanceMetric": "l2",
      "featureVersion": "chart-window-v1"
    },
    "appliedOptions": {
      "searchProfile": "fixed_window",
      "interval": "1d",
      "windowSize": 48,
      "distanceMetric": "l2",
      "topK": 1500,
      "filters": {
        "marketTypes": [],
        "timeframeMode": "EXACT_TIMEFRAME",
        "symbolMode": "SAME_SYMBOL_ONLY",
        "assetScope": "SAME_ASSET_CLASS",
        "instrumentTypeScope": "SAME_INSTRUMENT_TYPE",
        "productFormScope": "SAME_PRODUCT_FORM",
        "startTimeFrom": null,
        "endTimeTo": null,
        "excludeSymbols": [],
        "minAvgQuoteVolume": null,
        "minMaxQuoteVolume": null,
        "minTotalQuoteVolume": null,
        "minVolumeSpikeRatio": null
      },
      "rerankWeights": {
        "priceShape": 0.3,
        "candleShape": 0.3,
        "wick": 0.2,
        "volumePattern": 0.15,
        "volatility": 0.05
      }
    },
    "results": [
      {
        "rank": 1,
        "similarityScore": 0.87,
        "candidateListing": {
          "listingId": "binance-perp-btcusdt",
          "symbol": "BTCUSDT",
          "displayName": "BTC/USDT Perp",
          "assetClass": "crypto",
          "exchange": "BINANCE",
          "marketType": "USD_M_FUTURES",
          "instrumentType": "perpetual_future",
          "productForm": "derivative",
          "dataProvider": "binance",
          "currency": "USDT"
        },
        "chartTarget": {
          "listingId": "binance-perp-btcusdt",
          "timeframe": "1d",
          "startTime": 1735689600,
          "endTime": 1739836800,
          "highlightStartTime": 1735689600,
          "highlightEndTime": 1739836800
        }
      }
    ],
    "summary": {
      "status": "ok",
      "requestId": "100",
      "searchProfile": "fixed_window",
      "querySource": "image_extracted",
      "resultCount": 2,
      "topScore": 0.87
    }
  }
}
```

0건 검색 완료:

```json
{
  "requestId": 100,
  "status": "SUCCEEDED",
  "stage": "COMPLETED",
  "message": "No similar historical chart windows were found.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": {},
  "resultSet": {
    "status": "not_found",
    "searchProfile": "fixed_window",
    "querySource": "image_extracted",
    "resultCount": 0,
    "chartPreviewLimit": 4,
    "warnings": ["feature_table_not_found"],
    "missingFields": [],
    "query": {},
    "appliedOptions": {},
    "results": [],
    "summary": {
      "status": "not_found",
      "resultCount": 0,
      "topScore": null
    }
  }
}
```

추가 입력 필요:

```json
{
  "requestId": 100,
  "status": "NEEDS_INPUT",
  "stage": "INPUT_PATTERN_READY",
  "message": null,
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": {},
  "resultSet": null,
  "errorCode": "SEARCH_NEEDS_INPUT",
  "warnings": [{
    "code": "missing_chart_metadata"
  }],
  "missingFields": ["symbol", "timeframe"]
}
```

`NEEDS_INPUT`은 사용자용 `message`나 `errorMessage`를 전달하지 않는다. 프론트는 `errorCode`, `warnings[].code`, `missingFields`만으로 현재 언어의 문구와 필드명을 구성한다. 공개 누락 필드 코드는 `symbol`, `timeframe`, `asset_class`, `instrument_type`, `product_form`, `image`로 제한한다. 메인서버는 혼합 배포 중 들어오는 기존 `interval`, camelCase 분류 필드, `date_range`를 새 표준 코드로 정규화한다.

이 계약 적용 전에 저장된 대화 이력에는 기존 `message`, `errorMessage`, warning message 또는 구형 필드 별칭이 남아 있을 수 있다. 구조화된 코드가 있으면 프론트는 기존 문구를 무시하고 정규화된 코드로 표시해야 한다. 새로 저장하는 `NEEDS_INPUT` content에는 사용자용 문구를 포함하지 않는다.

이미지 재첨부 필요:

검색엔진이 캔들 구조를 인식하지 못하면 아래 ASSISTANT `contentJson`으로 전달한다. SSE의 `assistantContentJson`, 상태 조회·재접속 스냅샷, 대화 이력에 같은 내용이 저장된다.

```json
{
  "requestId": 100,
  "status": "NEEDS_INPUT",
  "stage": "ANALYZING_IMAGE",
  "message": null,
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": null,
  "resultSet": null,
  "errorCode": "IMAGE_REPLACEMENT_REQUIRED",
  "warnings": [{
    "code": "image_replacement_required"
  }],
  "missingFields": ["image"]
}
```

- `NEEDS_INPUT` + `IMAGE_REPLACEMENT_REQUIRED`는 이미지 재첨부 요청이며 `FAILED` 오류 코드 목록에 포함되지 않는다. 현재 요청은 종료되며 `completedAt`이 설정된다. `stage`가 `ANALYZING_IMAGE`여도 로딩을 종료한다.
- 후속 검색·자동 재시도·현재 요청의 폴링을 멈추고 새 이미지를 기존 메시지 업로드 API로 전송해 새 검색을 시작한다. 기존 이미지나 체크포인트를 재사용하지 않는다.
- 해당 `userMessageId`의 거절된 검색 이미지와 로컬 미리보기를 제거하고 `errorCode`와 warning code를 현재 언어의 재첨부 안내로 변환한다.
- 메인서버는 거절된 이미지의 표시본·미리보기·분석 임시본을 삭제한다. 첨부 조회는 즉시 404를 반환하고 대화 이력의 `attachments`에서도 제외한다. 삭제 실패 시 정리 작업에서 파일 삭제만 재시도한다.
- 일반 메타데이터 보완 요청의 `SEARCH_NEEDS_INPUT` 처리와 표시 이미지 보존 정책은 유지한다.

실패:

```json
{
  "requestId": 100,
  "status": "FAILED",
  "stage": "FAILED",
  "message": null,
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": {},
  "resultSet": null,
  "errorCode": "SEARCH_ENGINE_UNAVAILABLE"
}
```

`FAILED`의 공개 오류 코드는 아래 7개로 고정한다.

```text
SEARCH_CAPACITY_EXCEEDED
SEARCH_ENGINE_UNAVAILABLE
SEARCH_ENGINE_TIMEOUT
IMAGE_ANALYSIS_FAILED
PATTERN_EXTRACTION_FAILED
INVALID_REQUEST
UNKNOWN_SEARCH_ERROR
```

`FAILED`와 `NEEDS_INPUT` 응답은 사용자용 `message`나 `errorMessage`를 전달하지 않는다. 프론트는 구조화된 코드를 현재 언어의 i18n 문구로 변환하고, 알 수 없거나 누락된 실패 코드는 `UNKNOWN_SEARCH_ERROR`로 처리한다.
`SEARCH_CAPACITY_EXCEEDED`는 현재 검색 요청이 많으므로 잠시 후 다시 시도해 달라는 안내를 표시하고 이미지 검색을 자동으로 다시 제출하지 않는다.
`SEARCH_ENGINE_UNAVAILABLE`은 검색엔진 내부의 market symbol·market data·candidate 조회를 포함한 DB 또는 외부 의존성의 일시 장애도 나타낸다. 프론트는 이를 재시도 가능한 오류로 처리해 입력 초안과 이미지를 보존하고 잠시 후 다시 시도하도록 안내한다. 검색은 자동 재제출하지 않고 사용자의 명시적 재시도를 기다린다.

## 상태별 표시 규칙

```text
RUNNING      inputPattern이 있으면 입력 패턴 카드 표시, resultSet은 로딩 상태
SUCCEEDED    inputPattern과 resultSet 렌더링
NEEDS_INPUT  inputPattern이 있으면 유지하고 누락 필드에 맞는 사용자 보완 요청 표시
FAILED       inputPattern이 있으면 유지하고 errorCode를 현재 언어의 문구로 변환
```

`resultSet.status == "not_found"`이면 실패가 아니라 0건 결과로 표시한다.

`stage`는 진행 단계 힌트다. 프론트는 알 수 없는 `stage`를 무시하고 `status`, `inputPattern`, `resultSet` 존재 여부를 기준으로 렌더링한다.

## 결과 표시 규칙

```text
resultSet.results[0..3] -> 작은 차트 카드
resultSet.results[4..n] -> 접히는 목록 또는 텍스트 목록
chartPreviewLimit       -> 기본 4
```

결과는 `similarityScore` 내림차순으로 온다고 가정한다.

차트 상세 이동은 `result.chartTarget`을 사용한다.

```text
similarityScore
candidateListing.listingId
candidateListing.symbol
candidateListing.displayName
candidateListing.assetClass
candidateListing.instrumentType
candidateListing.productForm
chartTarget.listingId
chartTarget.timeframe
chartTarget.startTime
chartTarget.endTime
```

`candidateListing.listingId`와 `chartTarget.listingId`는 반드시 같아야 한다. 후보 정보는 결과 카탈로그에서 가져오며 `inputPattern.sourceChart`의 원본 종목 정보를 복사하지 않는다.

```text
/charts?listingId={listingId}&timeframe={timeframe}&startTime={startTime}&endTime={endTime}&highlightStartTime={highlightStartTime}&highlightEndTime={highlightEndTime}
```

`chartTarget.startTime`, `endTime`, `highlightStartTime`, `highlightEndTime`은 UTC epoch seconds다. 이는 마켓 캔들 API의 `GET /api/v1/market/candles` query parameter와 같은 단위다.

`listingId`는 마켓 catalog가 제공하는 전 세계적으로 안정적인 문자열 식별자다. 예: `binance-spot-btcusdt`, `krx-kosdaq-476060`.

## Warning Code

성공 결과의 `resultSet.warnings`는 Spring이 검색엔진 서버 warning에서 추출한 문자열 코드 목록이다. `NEEDS_INPUT`의 최상위 `warnings`는 `{code}` 객체 목록이며 `message`를 포함하지 않는다. 두 경우 모두 문장을 파싱하지 않고 code만 사용한다.

```text
low_image_quality
missing_chart_metadata
metadata_extraction_failed
search_intent_interpretation_failed
low_metadata_confidence
low_search_intent_confidence
unsupported_search_intent
unsupported_symbol
partial_date_range
invalid_search_option
market_data_lookup_failed
db_ohlcv_not_found
db_ohlcv_partial_coverage
db_ohlcv_recent_lag
image_extracted_fallback
image_tail_patched
image_tail_patch_failed
image_candle_extraction_failed
feature_table_not_found
candidate_search_failed
low_candidate_count
development_adapter
```

## 계약 방향

프론트 응답은 camelCase만 사용한다. 검색엔진 내부 응답의 snake_case 필드는 Spring이 `resultSet`으로 매핑하면서 정규화한다.

검색엔진 원본 옵션은 프론트에 `searchOptions`로 노출하지 않고, 실제 적용값이 필요한 경우 `appliedOptions`만 사용한다.
