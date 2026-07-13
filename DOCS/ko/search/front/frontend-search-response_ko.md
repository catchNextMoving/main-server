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
    "instrumentTypeScope": "ANY"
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
```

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
    "instrumentType": "perpetual",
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
    "instrumentType": "perpetual",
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
        "symbol": "BTCUSDT",
        "interval": "1d",
        "startTime": "2025-01-01T00:00:00Z",
        "endTime": "2025-02-18T00:00:00Z",
        "distance": 0.184,
        "score": 0.87,
        "marketType": "USD_M_FUTURES",
        "listingId": "binance-perp-btcusdt",
        "chartDataRef": "ohlcv:BTCUSDT:1d:2025-01-01T00:00:00Z:2025-02-18T00:00:00Z",
        "chartTarget": {
          "listingId": "binance-perp-btcusdt",
          "symbol": "BTCUSDT",
          "timeframe": "1d",
          "startTime": 1735689600,
          "endTime": 1739836800,
          "highlightStartTime": 1735689600,
          "highlightEndTime": 1739836800,
          "marketType": "USD_M_FUTURES",
          "chartDataRef": "ohlcv:BTCUSDT:1d:2025-01-01T00:00:00Z:2025-02-18T00:00:00Z"
        },
        "window": {
          "searchProfile": "fixed_window",
          "windowSize": 48
        },
        "scores": {
          "total": 0.87,
          "priceShape": 0.91,
          "candleShape": 0.84,
          "wick": 0.78,
          "volumePattern": 0.52,
          "volatility": 0.66
        },
        "metadata": {
          "marketType": "USD_M_FUTURES",
          "priceChangePct": 12.4,
          "volatility": 0.038,
          "avgQuoteVolume": 18000000000,
          "maxQuoteVolume": 44000000000,
          "totalQuoteVolume": 3450000000000,
          "volumeSpikeRatio": 2.7,
          "volumeTrendSlope": 0.18,
          "featureVersion": "chart-window-v1"
        },
        "explanation": "Similar fixed window."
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
  "message": "Search needs additional chart metadata.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": {},
  "resultSet": null,
  "errorCode": "SEARCH_NEEDS_INPUT",
  "errorMessage": "Missing chart metadata: symbol, interval"
}
```

실패:

```json
{
  "requestId": 100,
  "status": "FAILED",
  "stage": "FAILED",
  "message": "Search failed.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "inputPattern": {},
  "resultSet": null,
  "errorCode": "SEARCH_FAILED",
  "errorMessage": "..."
}
```

## 상태별 표시 규칙

```text
RUNNING      inputPattern이 있으면 입력 패턴 카드 표시, resultSet은 로딩 상태
SUCCEEDED    inputPattern과 resultSet 렌더링
NEEDS_INPUT  inputPattern이 있으면 유지하고 errorMessage를 기준으로 사용자 보완 요청
FAILED       inputPattern이 있으면 유지하고 실패 메시지 표시
```

`resultSet.status == "not_found"`이면 실패가 아니라 0건 결과로 표시한다.

`stage`는 진행 단계 힌트다. 프론트는 알 수 없는 `stage`를 무시하고 `status`, `inputPattern`, `resultSet` 존재 여부를 기준으로 렌더링한다.

## 결과 표시 규칙

```text
resultSet.results[0..3] -> 작은 차트 카드
resultSet.results[4..n] -> 접히는 목록 또는 텍스트 목록
chartPreviewLimit       -> 기본 4
```

결과는 `score` 내림차순으로 온다고 가정한다.

차트 상세 이동은 `result.chartTarget`을 사용한다.

결과 항목은 기존 호환 필드(`score`, `distance`, `listingId`)와 함께 progressive 표시용 필드를 포함할 수 있다.

```text
similarityScore
market.listingId
market.symbol
market.displayName
market.timeframe
window.startTime
window.endTime
```

```text
/charts?listingId={listingId}&timeframe={timeframe}&startTime={startTime}&endTime={endTime}&highlightStartTime={highlightStartTime}&highlightEndTime={highlightEndTime}
```

`chartTarget.startTime`, `endTime`, `highlightStartTime`, `highlightEndTime`은 UTC epoch seconds다. 이는 마켓 캔들 API의 `GET /api/v1/market/candles` query parameter와 같은 단위다.

`listingId`는 마켓 catalog와 같은 규칙으로 백엔드가 생성한다.

```text
SPOT           -> binance-spot-{symbol}
USD_M_FUTURES  -> binance-perp-{symbol}
COIN_M_FUTURES -> binance-coinm-perp-{symbol}
```

## Warning Code

`warnings`는 Spring이 검색엔진 서버의 warning object에서 `code`만 추출해 내려주는 문자열 코드 목록이다.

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
