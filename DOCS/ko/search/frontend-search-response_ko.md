# 프론트 검색 결과 계약

검색 결과는 `ASSISTANT` 채팅 메시지에 저장된다.

```text
messages[].role == ASSISTANT
messages[].contentJson
```

## 요청 contentJson
```json
{
  "resultLimit": 20,
  "searchPreferences": {
    "searchProfile": "multi_scale",
    "timeframeMode": "EXACT_TIMEFRAME",
    "symbolMode": "ANY_SYMBOL",
    "assetScope": "ANY_ASSET_CLASS",
    "instrumentTypeScope": "ANY"
  }
}
```

허용값:

```text
resultLimit: 10 | 20 | 30
searchProfile: fixed_window | multi_scale
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: SAME_ASSET_CLASS | ANY_ASSET_CLASS
instrumentTypeScope: SAME_INSTRUMENT_TYPE | ANY
```

## Polling
```text
GET /api/v1/chart-search/requests/{requestId}
```

Polling은 fallback이다. 메인 업데이트 경로는 SSE다.

## SSE
```text
GET /api/v1/chart-search/stream?threadId={threadId}
Accept: text/event-stream
```

이벤트 이름:

```text
chart-search
```

이벤트 데이터의 `assistantContentJson`은 assistant 메시지의 `contentJson`과 같은 구조다.

## Assistant contentJson
검색 중:

```json
{
  "requestId": 100,
  "status": "RUNNING",
  "message": "Searching similar historical chart windows.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "resultSet": null
}
```

검색 완료:

```json
{
  "requestId": 100,
  "status": "SUCCEEDED",
  "message": "Found 20 similar historical chart windows.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "resultSet": {
    "searchProfile": "multi_scale",
    "resultCount": 20,
    "chartPreviewLimit": 4,
    "results": [
      {
        "rank": 1,
        "similarityScore": 0.9123,
        "distance": 0.0877,
        "market": {
          "listingId": "binance-perp-btcusdt",
          "exchange": "BINANCE",
          "marketType": "USD_M_FUTURES",
          "market": "futures",
          "symbol": "BTCUSDT",
          "displayName": "BTC/USDT Perp",
          "timeframe": "1h"
        },
        "window": {
          "startTime": 1760000000,
          "endTime": 1760100000,
          "searchProfile": "multi_scale",
          "rawWindowSize": 192,
          "embeddingResolution": 48,
          "timeScaleRatio": 4.8
        },
        "outcome": {
          "afterReturn1": -0.0123,
          "afterReturn3": -0.0312,
          "afterReturn7": 0.0441,
          "maxRunup": 0.0812,
          "maxDrawdown": -0.0521
        },
        "chartTarget": {
          "listingId": "binance-perp-btcusdt",
          "timeframe": "1h",
          "startTime": 1759980000,
          "endTime": 1760140000,
          "highlightStartTime": 1760000000,
          "highlightEndTime": 1760100000
        },
        "previewFeature": null
      }
    ],
    "summary": {
      "topScore": 0.9123,
      "searchedTimeframes": ["1h", "4h"],
      "searchedMarketScope": "FUTURES_ONLY"
    }
  }
}
```

실패:

```json
{
  "requestId": 100,
  "status": "FAILED",
  "message": "Search failed.",
  "errorCode": "SEARCH_FAILED",
  "errorMessage": "..."
}
```

추가 입력 필요:

```json
{
  "requestId": 100,
  "status": "NEEDS_INPUT",
  "message": "Search needs additional chart metadata.",
  "errorCode": "SEARCH_NEEDS_INPUT",
  "errorMessage": "Missing chart metadata: symbol, interval"
}
```

## 표시 규칙
```text
resultSet.results[0..3] -> 작은 차트 카드
resultSet.results[4..n] -> 접히는 목록/텍스트 목록
chartPreviewLimit       -> 기본 4
```

`resultSet.searchProfile`은 검색 방식 표시와 탭/섹션 분리에 사용한다.

```text
fixed_window
multi_scale
```

`resultSet.results[]`는 similarity 내림차순이어야 한다.

## 필수 결과 필드
```text
market.listingId
market.symbol
market.displayName
market.timeframe
window.startTime
window.endTime
window.searchProfile
chartTarget.listingId
chartTarget.timeframe
chartTarget.startTime
chartTarget.endTime
chartTarget.highlightStartTime
chartTarget.highlightEndTime
```

차트 페이지 이동 URL:

```text
/charts?listingId={listingId}&timeframe={timeframe}&startTime={startTime}&endTime={endTime}&highlightStartTime={highlightStartTime}&highlightEndTime={highlightEndTime}
```

## 저장 정책
MVP에서는 최대 30개 결과를 `ASSISTANT.contentJson.resultSet.results[]`에 직접 저장한다.

나중에 payload가 커지면 아래 구조로 분리한다.

```text
ASSISTANT message -> requestId/status/summary
상세 결과         -> 별도 search result API
```
