# Search Session Handoff

This document is the handoff for continuing only the chart image search discussion in a new session.

## Goal
```text
User uploads a chart image and optional text in the workspace.
Backend finds similar historical candle windows.
Results are returned through an assistant chat message and chart navigation targets.
```

## Decisions
```text
MVP input: image required, prompt/content optional
Prompt-only search: excluded from MVP
Result limit: 10 | 20 | 30
Update path: SSE first, polling fallback
Progressive display: show inputPattern first, append resultSet later
Result storage: do not create one DB row per top-N candidate
```

## Search Settings
Current backend request shape:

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
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
searchProfile: fixed_window
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: SAME_ASSET_CLASS | ANY_ASSET_CLASS
instrumentTypeScope: SAME_INSTRUMENT_TYPE | ANY
productFormScope: SAME_PRODUCT_FORM | ANY
```

If `searchProfile` is omitted, Spring defaults it to `fixed_window`. Unsupported profiles are rejected with `CHAT_SEARCH_INVALID_PREFERENCE`.
Spring forwards the effective scope preferences to the search engine under `search_options.filters`: `timeframe_mode`, `symbol_mode`, `asset_scope`, `instrument_type_scope`, and `product_form_scope`. The ordinary spot/derivative option maps to `productFormScope`; exact instrument matching remains separate.

## Metadata Rules
```text
External source charts may continue with `querySource=image_extracted` when shape extraction succeeds. Source symbol, interval, and date range may be null under corresponding `ANY` scopes.
When a selected `SAME_*` or exact scope requires missing metadata, the search engine or Spring returns needs_clarification/NEEDS_INPUT with missingFields.
Spring does not fill search_options.window_size with an arbitrary default. If the frontend/user did not explicitly provide window_size, Spring omits it so the search engine metadata validation is not bypassed.
Use image_extracted fallback only when DB-source OHLCV lookup fails.
```

Ask for clarification only when selected settings require missing metadata:

```text
EXACT_TIMEFRAME and timeframe unknown -> ask timeframe
SAME_TIME_UNIT and time unit unknown -> ask minute/hour/day unit
SAME_SYMBOL_ONLY and symbol unknown -> ask symbol
SAME_ASSET_CLASS and assetClass unknown -> ask asset class
SAME_INSTRUMENT_TYPE and instrumentType unknown -> ask exact instrument type
SAME_PRODUCT_FORM and productForm unknown -> ask cash/derivative form
chart region not detected -> ask for another image
```

## Intent Example
User text:

```text
There were three upward spike candles that fell back down.
Now a fourth upward spike candle is forming.
I want to know what happened next in similar past cases.
```

Search intent:

```text
image feature: spike wick/body, rejection, repeated spikes, current position
prompt intent: repeated upward spikes with pullbacks, after the fourth spike
target: historical chart_window_feature candidates
ranking: image similarity + prompt intent weights
```

## Current Implementation
Implemented:

```text
chat_thread / chat_message / chat_attachment
chart_search_request
chart_search_result_set
legacy chart_window_feature draft table
fixed_window pgvector feature tables
multi_scale pgvector storage schema from V12
initial chart_window_feature precompute batch
ASSISTANT RUNNING message creation
search engine request/response DTOs and HTTP client
search engine request application/json multipart part integration verified
temporary high-quality analysis image artifact for search-engine input
progressive search engine endpoints integrated
  - POST /api/v1/searches/input-pattern
  - POST /api/v1/searches/results
chart_search_request.stage / input_pattern_json / search_context_json persistence
effective_search_options_json / effective_search_options_hash checkpoint persistence
progressive stage Idempotency-Key headers
structured 400/409/503 machine-code parsing and bounded Retry-After handling
searchProfile parsing and forwarding
staged search engine call job
SSE stream API
polling status API
ASSISTANT INPUT_PATTERN_READY/SUCCEEDED/FAILED update
frontend resultSet mapper
```

`/api/v1/searches/input-pattern` with `status=ok` must include both `input_pattern` and `search_context`. V2 effective options/hash are persisted and forwarded unchanged to `/results`; a mismatch between the top-level hash and the context hash stops the pipeline. `/api/v1/searches/results` with `status=ok` must include `result_set`. Missing required progressive fields are treated as a search-engine contract violation.

Spring builds `SearchEngineSearchRequest` and `SearchEngineResultsRequest` inside short transaction scopes and performs the search-engine HTTP calls with those plain DTOs. Do not pass a detached `ChartSearchRequest` entity across the HTTP boundary.

Spring sends the temporary analysis image referenced by `chart_search_request.analysis_image_json` to `/input-pattern`. The chat attachment `display` variant remains the user-facing representative file and is only used as a fallback when no analysis image reference is available. The analysis artifact is deleted best-effort after the search job no longer needs it.

Eligible JPEG/PNG uploads retain their original analysis bytes under the [analysis image bytes policy](../image/image-input-policy.md#analysis-image-bytes).

`listingId` must use the Spring market catalog format. `COIN_M_FUTURES` is `binance-coinm-perp-{symbol}`; `binance-coin-futures-{symbol}` is not supported by Spring currently.

`SearchEngineClient` uses `SimpleClientHttpRequestFactory` for multipart compatibility with the FastAPI/uvicorn search engine server. Do not switch it back to `JdkClientHttpRequestFactory` without passing a live search-engine multipart smoke test.

V12 adds `chart_window_feature_multi_scale` with raw sizes `48,72,96,120,144`, normalization resolution 96, `vector(384)`, and 25 L2 HNSW leaf indexes partitioned by interval and raw size. The separate `generateMultiScaleChartWindowFeaturesJob` now populates it with feature version `chart-multi-scale-v1`; its default raw sizes are `72,96,120,144`, while the V12 raw-size-48 partitions remain for compatibility. Reduction from 120/144 protects salient highs, lows, reversals, bodies, and wicks; metadata remains raw-window based and windows with missing candle intervals are rejected.

Fixed-window coverage now includes `168,192,216,240` for `1d,3d,1w` only. Short `5m,15m,30m` embeddings are limited to Binance BTCUSDT/ETHUSDT spot and USD-M perpetual listings and window sizes through 144. Binance windows with missing candle intervals are rejected. Stock daily generation remains deferred until stock ingestion exists; it must use preceding trading-session rows and exchange-calendar validation instead of calendar-duration lookback.

The settled retrieval policy uses fixed-window only below 48 detected candles and fixed-window plus multi-scale candidates at 48 or more candles. The latter path must deduplicate and apply a common reranker instead of comparing raw distances across embedding spaces. Spring's automatic/hybrid profile contract and search-engine routing are not implemented yet.

Main locations:

```text
weasel-api/src/main/kotlin/wcwdfu/weasel/search
weasel-core/src/main/kotlin/wcwdfu/weasel/search
DOCS/eng/search/chart-search-pipeline.md
DOCS/eng/search/front/frontend-search-response.md
```

## Not Implemented
```text
chart region extraction
image feature extraction
prompt intent extraction
feature generation operational verification
operational verification of multi_scale feature batch generation
fixed-window + multi-scale hybrid retrieval and common reranking for queries with at least 48 candles
live smoke test against progressive search engine endpoints
outcome calculation policy
```

## Next Discussion
1. Keep the chat/SSE/polling image-search regression path working end-to-end.
2. Run a live smoke test with Python `PROGRESSIVE_RESPONSE_V2_ENABLED=true`.
3. Enable `SEARCH_IDEMPOTENCY_REQUIRED=true` after the V2 integration check.
4. Operationally verify chart_window_feature_fixed_* generation.
5. Implement multi-scale feature generation and automatic hybrid retrieval.

## Architecture Note
```text
Spring API server: chat/search orchestration, DB persistence, SSE, auth, response contract
Search engine server: image analysis, feature extraction, prompt intent extraction, candidate ranking
DB: raw candles, window features, search request/result set
Frontend: workspace messages, SSE updates, top 4 chart cards, collapsed result list
```

A separate Python/FastAPI search engine server is the practical default. Image processing, embeddings, feature extraction, and vector-search experiments would make the Spring API server too heavy.
