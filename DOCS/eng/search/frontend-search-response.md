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
  "searchPreferences": {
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
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: SAME_ASSET_CLASS | ANY_ASSET_CLASS
instrumentTypeScope: SAME_INSTRUMENT_TYPE | ANY
```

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

## Assistant contentJson
Running:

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

Succeeded:

```json
{
  "requestId": 100,
  "status": "SUCCEEDED",
  "message": "Found 20 similar historical chart windows.",
  "requestedResultLimit": 20,
  "requestedResultOffset": 0,
  "resultSet": {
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
          "windowBars": 80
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

Failed:

```json
{
  "requestId": 100,
  "status": "FAILED",
  "message": "Search failed.",
  "errorCode": "SEARCH_FAILED",
  "errorMessage": "..."
}
```

## Display Rules
```text
resultSet.results[0..3] -> small chart cards
resultSet.results[4..n] -> collapsed/text list
chartPreviewLimit       -> default 4
```

`resultSet.results[]` must be sorted by similarity descending.

## Required Result Fields
```text
market.listingId
market.symbol
market.displayName
market.timeframe
window.startTime
window.endTime
chartTarget.listingId
chartTarget.timeframe
chartTarget.startTime
chartTarget.endTime
chartTarget.highlightStartTime
chartTarget.highlightEndTime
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
