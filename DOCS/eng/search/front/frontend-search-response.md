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
    "timeframeMode": "ANY_TIMEFRAME",
    "symbolMode": "ANY_SYMBOL",
    "assetScope": "ANY_ASSET_CLASS",
    "instrumentTypeScope": "ANY",
    "productFormScope": "ANY"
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
productFormScope: SAME_PRODUCT_FORM | ANY
```

The ordinary spot/derivative preference must set `productFormScope`; `instrumentTypeScope` is reserved for exact types such as `common_stock` or `spot_pair`.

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
        "productFormScope": "SAME_PRODUCT_FORM",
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
          "timeframe": "1h",
          "startTime": 1735689600,
          "endTime": 1735862400,
          "highlightStartTime": 1735689600,
          "highlightEndTime": 1735862400
        }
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

Additional input required:

```json
{
  "requestId": 100,
  "status": "NEEDS_INPUT",
  "stage": "INPUT_PATTERN_READY",
  "message": null,
  "inputPattern": {},
  "resultSet": null,
  "errorCode": "SEARCH_NEEDS_INPUT",
  "warnings": [{ "code": "missing_chart_metadata" }],
  "missingFields": ["symbol", "timeframe"]
}
```

`NEEDS_INPUT` does not expose a user-facing `message` or `errorMessage`. The frontend composes localized copy and field labels from `errorCode`, `warnings[].code`, and `missingFields`. Public missing-field codes are limited to `symbol`, `timeframe`, `asset_class`, `instrument_type`, `product_form`, and `image`. During mixed-version deployments Spring normalizes legacy `interval`, camelCase classification fields, and `date_range` aliases to this contract.

Chat history written before this contract may still contain legacy `message`, `errorMessage`, warning messages, or legacy field aliases. When structured codes are present, clients must ignore that legacy copy and render from the normalized codes. Newly written `NEEDS_INPUT` content does not include user-facing copy.

Image replacement required:

HTTP 200 `needs_clarification` with warning code `image_replacement_required` becomes ASSISTANT `contentJson` with `status=NEEDS_INPUT`, `errorCode=IMAGE_REPLACEMENT_REQUIRED`, `warnings=[{"code":"image_replacement_required"}]`, `missingFields=["image"]`, and `inputPattern=null`, `resultSet=null`. User-facing warning messages are not forwarded. This content is preserved in SSE `assistantContentJson`, polling, reconnect snapshots, and chat history.

`IMAGE_REPLACEMENT_REQUIRED` is outside the `FAILED` code list. The request ends with `completedAt` set; stop loading even though `stage` remains `ANALYZING_IMAGE`. Stop follow-up searches, automatic retries, and polling for this request. Remove the rejected search image and local preview from the associated `userMessageId`. Ask for a new image through the existing message upload API to start a new search; do not reuse the image or checkpoint. Translate the structured codes with the current locale.

The backend deletes display, preview, and temporary analysis images. Attachment reads immediately return 404 and chat history excludes the rejected attachment. Failed file deletion is retried by cleanup without rerunning the search. Ordinary `SEARCH_NEEDS_INPUT` metadata clarification continues to preserve the display image.

Failed:

```json
{
  "requestId": 100,
  "status": "FAILED",
  "stage": "FAILED",
  "message": null,
  "inputPattern": {},
  "resultSet": null,
  "errorCode": "SEARCH_ENGINE_UNAVAILABLE"
}
```

Public `FAILED` error codes are limited to:

```text
SEARCH_CAPACITY_EXCEEDED
SEARCH_ENGINE_UNAVAILABLE
SEARCH_ENGINE_TIMEOUT
IMAGE_ANALYSIS_FAILED
PATTERN_EXTRACTION_FAILED
INVALID_REQUEST
UNKNOWN_SEARCH_ERROR
```

`FAILED` and `NEEDS_INPUT` responses do not carry a user-facing `message` or `errorMessage`. The frontend translates their structured codes with the current locale and falls back to `UNKNOWN_SEARCH_ERROR` for missing or unknown failure codes.
For `SEARCH_CAPACITY_EXCEEDED`, tell the user that search traffic is high and to try again shortly. Do not automatically resubmit the image search.
`SEARCH_ENGINE_UNAVAILABLE` also covers temporary database or external-dependency failures inside the search engine, including market-symbol, market-data, and candidate lookup failures. Treat it as retryable: preserve the user's draft and image, tell the user to try again shortly, and wait for an explicit retry instead of automatically resubmitting the search.

## Display Rules
```text
RUNNING with inputPattern -> show the input pattern card and keep resultSet loading
SUCCEEDED                 -> render inputPattern and resultSet
NEEDS_INPUT               -> keep inputPattern if present and show the missing-input guidance
FAILED                    -> keep inputPattern if present and translate errorCode with the current locale
resultSet.results[0..3] -> small chart cards
resultSet.results[4..n] -> collapsed/text list
chartPreviewLimit       -> default 4
```

Unknown `stage` values must be ignored. Render from `status`, `inputPattern`, and `resultSet`.

`resultSet.results[]` must be sorted by `similarityScore` descending.
`resultSet.warnings` is a list of warning code strings normalized by Spring from search-engine warning objects.

## Required Result Fields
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
chartTarget.highlightStartTime
chartTarget.highlightEndTime
window.startTime
window.endTime
```

`candidateListing.listingId` and `chartTarget.listingId` must be identical. Candidate metadata always comes from the result catalog and must never be copied from `inputPattern.sourceChart`.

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
