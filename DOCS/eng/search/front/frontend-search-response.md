# Frontend Search Result Contract

Search output is stored in the `ASSISTANT` chat message.

```text
messages[].role == ASSISTANT
messages[].contentJson
```

## Request contentJson
```json
{
  "resultLimit": 20,
  "resultOffset": 0,
  "searchPreferences": {
    "searchProfile": "fixed_window",
    "timeframeMode": "EXACT_TIMEFRAME",
    "symbolMode": "ANY_SYMBOL",
    "assetScope": "ANY_ASSET_CLASS",
    "instrumentTypeScope": "ANY"
  }
}
```

Allowed values:

```text
resultLimit: 10 | 20 | 30
resultOffset: 0 or greater
searchProfile: fixed_window
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: SAME_ASSET_CLASS | ANY_ASSET_CLASS
instrumentTypeScope: SAME_INSTRUMENT_TYPE | ANY
```

If `searchProfile` is omitted, Spring defaults it to `fixed_window`. Unsupported profiles are rejected with `CHAT_SEARCH_INVALID_PREFERENCE` before a search job is created.

## Polling
```text
GET /api/v1/chart-search/requests/{requestId}
```

Polling is a fallback. The main update path is SSE.

## SSE
```text
GET /api/v1/chart-search/stream?threadId={threadId}
Accept: text/event-stream
```

Event name:

```text
chart-search
```

Event data includes `assistantContentJson`, which has the same shape as the assistant message `contentJson`.
Event data also includes top-level `status` and `stage` for quick routing, but the UI should render from `assistantContentJson`.

## Assistant contentJson
Running:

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

Input pattern ready:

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

`inputPattern.extractionMethod` identifies the data source used to build the input pattern.

- `database`: original OHLCV data from the database
- `database_with_image_tail`: database OHLCV supplemented with the latest missing intervals extracted from the image
- `image_fallback`: image recognition fallback because the database range was insufficient

Older searches may omit this field, so the frontend must allow a missing or `null` value.
The internal `searchContext.querySource` remains required for the `/results` request and is not replaced by `extractionMethod`.
The corresponding values are `db_ohlcv`, `db_ohlcv_with_image_tail`, and `image_extracted`.

Succeeded:

```json
{
  "requestId": 100,
  "status": "SUCCEEDED",
  "stage": "COMPLETED",
  "message": "Found 20 similar historical chart windows.",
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
    "resultCount": 20,
    "chartPreviewLimit": 4,
    "warnings": [],
    "missingFields": [],
    "query": {
      "symbol": "BTCUSDT",
      "interval": "1h",
      "rangeStart": "2026-01-01T00:00:00Z",
      "rangeEnd": "2026-01-02T16:00:00Z",
      "detectedCandleCount": 48,
      "searchProfile": "fixed_window",
      "windowSize": 48,
      "distanceMetric": "l2",
      "featureVersion": "chart-window-v1"
    },
    "appliedOptions": {
      "searchProfile": "fixed_window",
      "interval": "1h",
      "windowSize": 48,
      "distanceMetric": "l2",
      "topK": 20,
      "filters": {
        "marketTypes": ["USD_M_FUTURES"],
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
      "rerankWeights": {}
    },
    "results": [
      {
        "rank": 1,
        "symbol": "BTCUSDT",
        "interval": "1h",
        "startTime": "2025-01-01T00:00:00Z",
        "endTime": "2025-01-03T00:00:00Z",
        "distance": 0.184,
        "score": 0.87,
        "marketType": "USD_M_FUTURES",
        "listingId": "binance-perp-btcusdt",
        "chartDataRef": "ohlcv:BTCUSDT:1h:2025-01-01T00:00:00Z:2025-01-03T00:00:00Z",
        "chartTarget": {
          "listingId": "binance-perp-btcusdt",
          "symbol": "BTCUSDT",
          "timeframe": "1h",
          "startTime": 1735689600,
          "endTime": 1735862400,
          "highlightStartTime": 1735689600,
          "highlightEndTime": 1735862400,
          "marketType": "USD_M_FUTURES",
          "chartDataRef": "ohlcv:BTCUSDT:1h:2025-01-01T00:00:00Z:2025-01-03T00:00:00Z"
        },
        "window": {
          "searchProfile": "fixed_window",
          "windowSize": 48
        },
        "scores": {},
        "metadata": {},
        "explanation": "Similar fixed window."
      }
    ],
    "summary": {
      "status": "ok",
      "requestId": "100",
      "searchProfile": "fixed_window",
      "querySource": "image_extracted",
      "resultCount": 20,
      "topScore": 0.87
    }
  }
}
```

Failed:

```json
{
  "requestId": 100,
  "status": "FAILED",
  "stage": "FAILED",
  "message": "Search failed.",
  "inputPattern": {},
  "resultSet": null,
  "errorCode": "SEARCH_FAILED",
  "errorMessage": "..."
}
```

## Display Rules
```text
RUNNING with inputPattern -> show the input pattern card and keep resultSet loading
SUCCEEDED                 -> render inputPattern and resultSet
NEEDS_INPUT/FAILED        -> keep inputPattern if present and show the message/error
resultSet.results[0..3] -> small chart cards
resultSet.results[4..n] -> collapsed/text list
chartPreviewLimit       -> default 4
```

Unknown `stage` values must be ignored. Render from `status`, `inputPattern`, and `resultSet`.

`resultSet.results[]` must be sorted by score descending.
`resultSet.warnings` is a list of warning code strings normalized by Spring from search-engine warning objects.

## Required Result Fields
```text
symbol
interval
startTime
endTime
score
similarityScore
distance
listingId
market.listingId
market.symbol
market.displayName
market.timeframe
chartTarget.listingId
chartTarget.timeframe
chartTarget.startTime
chartTarget.endTime
chartTarget.highlightStartTime
chartTarget.highlightEndTime
window.startTime
window.endTime
```

Chart page URL:

```text
/charts?listingId={listingId}&timeframe={timeframe}&startTime={startTime}&endTime={endTime}&highlightStartTime={highlightStartTime}&highlightEndTime={highlightEndTime}
```

## Storage Policy
MVP stores up to 30 results directly in `ASSISTANT.contentJson.resultSet.results[]`.

If result payloads grow later:

```text
ASSISTANT message -> requestId/status/summary
detail results    -> separate search result API
```
