# Chart Image Search Pipeline

The persistence and SSE flow below applies to member workspace searches. See [Guest search API](guest-chart-search.md) for the one-response landing-page flow.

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

The frontend sends `contentJson` as an `application/json` multipart part. The Spring API stores normalized search settings on `chart_search_request.search_settings_json`.
If `searchProfile` is omitted, Spring stores `fixed_window`. Unsupported profiles are rejected before the search job is created.
Spring also forwards the effective search scope preferences to the search engine under `search_options.filters` as `timeframe_mode`, `symbol_mode`, `asset_scope`, `instrument_type_scope`, and `product_form_scope`. The search engine must use these fields as candidate restrictions, not just UI metadata. `assetClass`, exact `instrumentType`, and `productForm` (`cash`, `derivative`, or `unknown`) are independent axes. The ordinary spot/derivative UI preference maps to `productFormScope`; exact instrument matching remains a separate advanced restriction.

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
SAME_ASSET_CLASS && asset class unknown -> ask asset class
SAME_INSTRUMENT_TYPE && instrument type unknown -> ask instrument type
SAME_PRODUCT_FORM && product form unknown -> ask product form
chart region not detected            -> ask for another image
metadata conflict                    -> ask for confirmation
```

`sourceChart` describes the uploaded chart. Search results describe catalog candidates through `candidateListing`; source metadata must never overwrite candidate listing identifiers. `candidateListing.listingId` and `chartTarget.listingId` must match. The `market_symbol` table remains in place for FK compatibility but is generalized as a listing catalog with `listing_id`, `display_name`, `asset_class`, `exchange`, `market_type`, `instrument_type`, `product_form`, `data_provider`, and `currency`.

## Search Account Tier
At admission, the main server resolves the [account tier](../user/account.md#account-tier) and persists it in `chart_search_request.account_tier`.
Migration V38 defaults existing searches and inserts from older main-server versions to `FREE`.
Both `SearchEngineSearchRequest` and `SearchEngineResultsRequest` send this snapshot as top-level `account_tier`.
Client settings and engine-returned `search_context` cannot determine the tier. Neither phase nor an automatic retry re-queries the subscription.
Engine-side enforcement and compatibility requirements are defined in the [engine contract](../../ko/search/search-engine-server/search-engine-server-contract_ko.md#이용-등급-전달).

## Search Executor Capacity

The [load-test runbook](../../ko/search/load-test-runbook_ko.md) distinguishes fixture authentication
evidence from pending search-load and production-deployment verification. The operator-only
`weasel-api:loadFixtureBootJar` tool is excluded from the production API JAR. It provisions
separate synthetic ADMIN/FREE accounts with genuine Spring Session authentication, not Google accounts.
The first user-load stage is four users. Session manifests are secrets; never publish them or include
them in k6 archives. The primary closed-user harness keeps one SSE connection per user and performs
one status GET per known search only after that user's SSE session ends. REST success cannot replace
missing SSE completion. Reconnects and snapshot recovery are counted separately. The auxiliary
arrival-rate mode includes one SSE connection setup per search and is not equivalent to persistent UI traffic.
`purge-empty` only deletes unused fixtures. Used fixtures require normal thread deletion, followed by
`audit-search`/`purge-search` with the real attachment storage mounted read-only. Active searches,
remaining files, unexpected ownership, and unrelated FK activity block the purge. These tools have
local/mock and isolated DB/Redis evidence, not live search-load or operating cleanup evidence.
Temporary Nginx exemptions require operator sudo and must be applied only immediately before the experiment.

Each API instance uses a fixed pool of `CHART_SEARCH_WORKER_COUNT` workers (default 4)
and a bounded queue of `CHART_SEARCH_QUEUE_CAPACITY` tasks (default 16). Workers are
used before tasks are queued. Worker count must be positive and queue capacity must
be nonnegative; zero disables waiting. This is separate from the per-account limit
of two active searches.

These defaults are a load-testing starting point, not a throughput or latency guarantee.
Check search-engine and database capacity before increasing workers. On saturation,
the launcher terminates the job as `FAILED / SEARCH_CAPACITY_EXCEEDED`; it does
not run the work on the submitting thread or silently discard it. HTTP admission
success must not be counted as completed-search success. The public code is persisted
and delivered through SSE, polling, and reconnect snapshots so the frontend can show
a localized high-traffic retry-later message without rendering internal diagnostics.

Compare `executor_active_threads`, `executor_queued_tasks`, completed searches per
second, queue wait, and search-engine stage latency. Queue size divided by completion
throughput is only a rough saturated-wait estimate, not an upper bound. The execution
lease starts at PENDING creation, so queue wait must not exhaust that lease (default
120 seconds). Overlapping API instances during deployment can increase aggregate
execution slots. Shutdown waiting and existing failure/recovery contracts are retained.

## Async Flow
```text
1. Store USER chat_message and chat_attachment
2. Create a temporary analysis image artifact, preserving eligible JPEG/PNG upload bytes
3. Create chart_search_request as PENDING, including analysis_image_json and execution owner/lease
4. Store ASSISTANT message with status RUNNING, inputPattern null, and resultSet null
5. Start the job after commit, transition to RUNNING, and call POST /api/v1/searches/input-pattern with the analysis image and stage Idempotency-Key
6. Store input_pattern, search_context, effective search options, and their hash
7. Update ASSISTANT contentJson.inputPattern
8. Notify frontend through SSE with RUNNING + stage=INPUT_PATTERN_READY
9. Call search engine POST /api/v1/searches/results with the stored checkpoint options and stage Idempotency-Key
10. Store result_set in chart_search_result_set and ASSISTANT.contentJson.resultSet
11. Mark chart_search_request as SUCCEEDED + stage=COMPLETED
12. Notify frontend through SSE
13. Delete the temporary analysis image best-effort from the search job cleanup path
14. Keep polling status API as fallback
```

Search-engine HTTP calls can be long-running. Spring should keep only the persistence steps inside short DB transactions and emit SSE after commit. Before leaving a transaction boundary, Spring builds plain request DTOs for the next search-engine call; long-running HTTP calls must not depend on a detached JPA entity.

Analysis filename/MIME and bytes follow the [analysis image bytes policy](../image/image-input-policy.md#analysis-image-bytes), including orientation conversion, HTTP retries, and existing JPEG reference compatibility.

If step 5 returns `needs_clarification` / `image_replacement_required`, skip checkpoint persistence and `/results`. Persist `NEEDS_INPUT`, the public `errorCode`, code-only `warnings`, normalized `missingFields`, and attachment rejection in the same transaction, then publish through the existing Redis Pub/Sub → SSE path after commit. Do not persist or forward user-facing copy; the frontend localizes the structured codes. Reconnect snapshots and polling read the persisted state. File deletion and cleanup retries follow the [image input policy](../image/image-input-policy.md).

## Search-engine failure mapping

Spring maps search-engine diagnostics to the existing public error contract before persisting the final state. It keeps the original machine code and diagnostic message in `chart_search_request.error_message`; exception paths also retain the cause in server logs. Failed REST responses and SSE `assistantContentJson` expose neither.

| Search-engine source code | Public error code | Classification |
| --- | --- | --- |
| `candidate_search_failed`, `market_data_lookup_failed`, `market_symbol_lookup_failed` | `SEARCH_ENGINE_UNAVAILABLE` | Database or external dependency temporarily unavailable |
| terminal `search_intent_interpretation_failed` | `SEARCH_ENGINE_UNAVAILABLE` | External intent provider unavailable; ordinary fallback warnings remain non-terminal |
| `image_validation_failed`, terminal `low_image_quality`, `metadata_extraction_failed` | `IMAGE_ANALYSIS_FAILED` | Image validation or metadata analysis failure |
| `image_candle_extraction_failed`, terminal `image_tail_patch_failed` | `PATTERN_EXTRACTION_FAILED` | Candle or pattern extraction failure |
| `invalid_search_option`, terminal `unsupported_symbol`, or response status `invalid_request` | `INVALID_REQUEST` | Invalid search input |
| `ranking_failed` | `UNKNOWN_SEARCH_ERROR` | Known internal ranking failure without a matching public category |
| any unrecognized code | `UNKNOWN_SEARCH_ERROR` | Truly unclassified failure |

The table applies only when the overall response is terminal. The current non-terminal warning set is `image_replacement_required`, `low_image_quality`, `missing_chart_metadata`, `low_metadata_confidence`, `db_ohlcv_not_found`, `db_ohlcv_partial_coverage`, `db_ohlcv_recent_lag`, `image_tail_patched`, `image_tail_patch_failed`, `image_extracted_fallback`, `image_candle_extraction_failed`, `partial_date_range`, `low_candidate_count`, `feature_table_not_found`, `development_adapter`, `search_intent_interpretation_failed`, `low_search_intent_confidence`, `unsupported_search_intent`, and `account_tier_restricted`. These keep their existing `NEEDS_INPUT`, fallback, warning, or zero-result semantics when the response status is not terminal.

Progressive HTTP machine codes use the same boundary. `IDEMPOTENCY_STORE_UNAVAILABLE` maps to `SEARCH_ENGINE_UNAVAILABLE`, and exhausted `REQUEST_IN_PROGRESS` retries map to `SEARCH_ENGINE_TIMEOUT`. Known server-to-server contract conflicts (`IDEMPOTENCY_KEY_REQUIRED`, `INVALID_IDEMPOTENCY_KEY`, `IDEMPOTENCY_KEY_REUSED`, account-tier context/mismatch, feature/context version mismatch, and search-options mismatch) map explicitly to `UNKNOWN_SEARCH_ERROR`; they are not presented as user input mistakes. Unknown machine codes also remain `UNKNOWN_SEARCH_ERROR`.

The mapped public code is stored in `chart_search_request.error_code` and ASSISTANT `contentJson.errorCode`. Polling, the final SSE event, and reconnect snapshots must expose the same value. `SEARCH_ENGINE_UNAVAILABLE` is retryable in the UI, but the frontend must preserve the draft/image and wait for an explicit retry rather than automatically resubmit.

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
chart_window_feature_fixed_72.embedding  vector(288)
chart_window_feature_fixed_96.embedding  vector(384)
chart_window_feature_fixed_120.embedding vector(480)
chart_window_feature_fixed_144.embedding vector(576)
chart_window_feature_fixed_168.embedding vector(672)
chart_window_feature_fixed_192.embedding vector(768)
chart_window_feature_fixed_216.embedding vector(864)
chart_window_feature_fixed_240.embedding vector(960)
```

Fixed-window interval coverage is policy-based. Window sizes through 144 support `1h,4h,1d,3d,1w`; `5m,15m,30m` are additionally supported only for Binance BTCUSDT and ETHUSDT spot and USD-M perpetual listings. Window sizes `168,192,216,240` support only `1d,3d,1w`. Each allowed interval has its own L2 HNSW leaf partition. Binance windows containing a missing interval are rejected.

Stock daily feature generation is deferred until a stock data ingestor exists. It must fetch the preceding `window size - 1` trading sessions by row count, align strides by trading-session ordinal, and use an exchange calendar to distinguish expected closures from missing data; calendar-duration lookback is not valid for stock daily candles.

The multi-scale storage target is `chart_window_feature_multi_scale`. It stores raw windows of `48,72,96,120,144` candles after normalization to `embedding_resolution = 96`, producing `vector(384)` from four features per normalized candle. The table is list-partitioned first by `interval_code` and then by `raw_window_size`; each of the 25 leaf partitions has its own L2 HNSW index. Its initial feature version is `chart-multi-scale-v1`, and it denormalizes `exchange`, `market_type`, and `symbol` alongside the same volatility and volume summary metadata used by fixed-window storage.

The settled hybrid retrieval policy is:

```text
detected candle count < 48  -> fixed-window only
detected candle count >= 48 -> fixed-window + multi-scale candidates
                               -> deduplicate -> common reranking -> final top-K
```

Raw distances from the two retrieval paths are not directly comparable. The automatic/hybrid request contract, candidate merge, and common reranker are not implemented yet; Spring currently continues to accept only `fixed_window`.

The legacy `chart_window_feature` table is an early draft and is not the fixed-window vector-search target.

## Result Storage

Per-request engine selection and deployable artifact readiness are defined in [Search Engine Platform](search-engine-platform.md). Experimental engine implementations and their local migrations stay on `local` and `experiment/*` branches.

V2 schema, synchronized writes and separate operator jobs follow [Search V2 Operations](search-v2-operations.md).

```text
chart_search_request 1 row
chart_search_request.input_pattern_json stores display inputPattern
inputPattern.extractionMethod stores the frontend display data source:
  database | database_with_image_tail | image_fallback
chart_search_request.search_context_json stores internal /results payload
chart_search_request.effective_search_options_json stores the exact Python-adjusted /results options
chart_search_request.effective_search_options_hash stores the canonical options hash
chart_search_result_set 1 row
ASSISTANT.contentJson.inputPattern is available before resultSet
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
multi_scale pgvector storage schema from V12
initial chart window feature generation batch
ASSISTANT RUNNING message creation
search engine request/response DTOs and HTTP client
search engine request application/json multipart part integration verified
temporary high-quality analysis image artifact for search-engine input
progressive search engine endpoints integrated
  - POST /api/v1/searches/input-pattern
  - POST /api/v1/searches/results
chart_search_request.stage / input_pattern_json / search_context_json persistence
effective_search_options_json / effective_search_options_hash checkpoint persistence
progressive Idempotency-Key and structured 400/409/503 machine-code handling
bounded Retry-After processing for REQUEST_IN_PROGRESS and IDEMPOTENCY_STORE_UNAVAILABLE
searchProfile parsing and forwarding
staged search engine call job
polling status API
SSE stream API
ASSISTANT update to INPUT_PATTERN_READY/SUCCEEDED/FAILED
frontend resultSet mapper
```

The main-server search-engine HTTP client uses `SimpleClientHttpRequestFactory` for multipart compatibility with the FastAPI/uvicorn search engine server. Do not switch it back to `JdkClientHttpRequestFactory` without passing a live search-engine multipart smoke test.

Not implemented:

```text
feature generation operational verification
fixed-window + multi-scale hybrid retrieval and common reranking for queries with at least 48 candles
result-reference follow-ups
```

## Next Work
```text
1. Keep an end-to-end regression path for chat/SSE/polling image search.
2. Run a live progressive smoke test with `PROGRESSIVE_RESPONSE_V2_ENABLED=true`.
3. Enable `SEARCH_IDEMPOTENCY_REQUIRED=true` after the integration check.
4. Operationally verify chart_window_feature_fixed_* batch generation.
5. Operationally verify chart_window_feature_multi_scale batch generation.
6. Implement automatic hybrid retrieval and common reranking for queries with at least 48 candles.
```
