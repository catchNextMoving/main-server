# Chart Image Search Pipeline

## Input Policy
```text
image: required
prompt/content: optional
contentJson: optional application/json multipart part for search settings
```

Prompt-only search is excluded from MVP.

## Request Settings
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

The frontend sends `contentJson` as an `application/json` multipart part. The Spring API stores normalized search settings on `chart_search_request.search_settings_json`.
If `searchProfile` is omitted, Spring stores `fixed_window`. Unsupported profiles are rejected before the search job is created.
Spring also forwards the effective search scope preferences to the search engine under `search_options.filters` as `timeframe_mode`, `symbol_mode`, `asset_scope`, and `instrument_type_scope`. The search engine must use these fields as candidate restrictions, not just UI metadata.

## Search Cases
```text
image + prompt -> image feature + prompt intent weights
image only     -> image feature only
load more      -> explicit UI control, not natural language
```

Prompt text is not searched directly. It should be translated into a structured `pattern_spec` that can adjust event-summary filters, similarity weights, reranking, and result explanations.

## Metadata Rules
Symbol, date range, and timeframe are auxiliary by default.

Ask again only when selected settings require missing metadata.

```text
EXACT_TIMEFRAME && timeframe unknown -> ask timeframe
SAME_TIME_UNIT && time unit unknown  -> ask time unit
SAME_SYMBOL_ONLY && symbol unknown   -> ask symbol
chart region not detected            -> ask for another image
metadata conflict                    -> ask for confirmation
```

## Async Flow
```text
1. Store USER chat_message and chat_attachment
2. Create chart_search_request as RUNNING
3. Store ASSISTANT message with status RUNNING and resultSet null
4. Extract image feature
5. Extract prompt intent if content exists
6. Search chart_window_feature candidates
7. Store normalized query/appliedOptions/warnings/missingFields/results
8. Store chart_search_result_set
9. Update ASSISTANT contentJson to SUCCEEDED or FAILED
10. Notify frontend through SSE
11. Keep polling status API as fallback
```

## Feature Draft
```text
shape vector
direction/return-like sequence
wick/body ratios
spike/rejection events
volatility expansion/compression
volume spike, if visible
intent weights
```

OHLCV normalization v1 should be finalized before real search implementation. The current direction is to discard absolute price level and compare normalized close path, returns, candle range/body/wick ratios, and optional volume features across fixed-size windows.

Precomputed window feature:

```text
chart_window_feature
- market_symbol_id
- interval_code
- window_start_time
- window_end_time
- window_bars
- feature_version
- shape_feature_json
- event_summary_json
```

The fixed-window vector-search target is the `chart_window_feature_fixed_*` table family:

```text
chart_window_feature_fixed_12.embedding  vector(48)
chart_window_feature_fixed_24.embedding  vector(96)
chart_window_feature_fixed_48.embedding  vector(192)
chart_window_feature_fixed_96.embedding  vector(384)
```

The legacy `chart_window_feature` table is an early draft and is not the fixed-window vector-search target.

## Result Storage
```text
chart_search_request 1 row
chart_search_result_set 1 row
ASSISTANT.contentJson.resultSet contains up to 30 results for MVP
```

Do not store one DB row per top-N candidate by default.

## Result Display
```text
results[0..3] -> small chart cards
results[4..n] -> collapsed/text list
```

Each result must include `chartTarget`.

```json
{
  "listingId": "binance-perp-btcusdt",
  "timeframe": "1h",
  "startTime": 1759980000,
  "endTime": 1760140000,
  "highlightStartTime": 1760000000,
  "highlightEndTime": 1760100000
}
```

## Excluded From MVP
```text
prompt-only search requests
natural-language "show 20 more" handling
result-reference follow-ups like "explain result #2"
previous-search-context follow-ups
```

## Current Status
Implemented:

```text
chat_thread / chat_message / chat_attachment
chart_search_request
chart_search_result_set
legacy chart_window_feature draft table
fixed_window pgvector feature tables
initial chart window feature generation batch
ASSISTANT RUNNING message creation
search engine request/response DTOs and HTTP client
search engine request application/json multipart part integration verified
searchProfile parsing and forwarding
search engine call job
polling status API
SSE stream API
ASSISTANT update to SUCCEEDED/FAILED
frontend resultSet mapper
```

The main-server search-engine HTTP client uses `SimpleClientHttpRequestFactory` for multipart compatibility with the FastAPI/uvicorn search engine server. Do not switch it back to `JdkClientHttpRequestFactory` without passing a live search-engine multipart smoke test.

Not implemented:

```text
feature generation operational verification
multi_scale feature storage schema and batch generation
result-reference follow-ups
```

## Next Work
```text
1. Keep an end-to-end regression path for chat/SSE/polling image search.
2. Harden failure and timeout mapping.
3. Operationally verify chart_window_feature_fixed_* batch generation.
4. Keep multi_scale out until a separate profile/index design is approved.
```
