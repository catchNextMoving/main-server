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
Result storage: do not create one DB row per top-N candidate
```

## Search Settings
Current backend request shape:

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
timeframeMode: ANY_TIMEFRAME | EXACT_TIMEFRAME | SAME_TIME_UNIT
symbolMode: ANY_SYMBOL | SAME_SYMBOL_ONLY
assetScope: SAME_ASSET_CLASS | ANY_ASSET_CLASS
instrumentTypeScope: SAME_INSTRUMENT_TYPE | ANY
```

## Metadata Rules
```text
symbol/date range/timeframe are not required by default.
Search must be possible from chart-shape features alone.
```

Ask for clarification only when selected settings require missing metadata:

```text
EXACT_TIMEFRAME and timeframe unknown -> ask timeframe
SAME_TIME_UNIT and time unit unknown -> ask minute/hour/day unit
SAME_SYMBOL_ONLY and symbol unknown -> ask symbol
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
chart_window_feature
ASSISTANT RUNNING message creation
mock background search job
SSE stream API
polling status API
ASSISTANT SUCCEEDED/FAILED update
frontend resultSet DTO draft
```

Main locations:

```text
weasel-api/src/main/java/wcwdfu/weasel/search
weasel-core/src/main/java/wcwdfu/weasel/search
DOCS/eng/search/chart-search-pipeline.md
DOCS/eng/search/frontend-search-response.md
```

## Not Implemented
```text
analysis server call
chart region extraction
image feature extraction
prompt intent extraction
OHLCV window feature generation
shape_vector storage/search
event_summary generation
future_return_summary generation
pattern_spec generation
chart_window_feature precompute batch and feature_version policy
real similarity search
real result mapper
```

## Next Discussion
1. Revisit `chart_window_feature` around vector/index requirements.
2. Finalize OHLCV window normalization v1.
3. Finalize the natural-language `pattern_spec` schema.
4. Define the feature generation batch and `feature_version` policy.
5. Confirm the MVP search approach as `event_summary` filtering plus vector distance.
6. Evaluate pgvector/HNSW for larger-scale search.

## Architecture Note
```text
Spring API server: chat/search orchestration, DB persistence, SSE, auth, response contract
Analysis server: image analysis, feature extraction, prompt intent extraction, candidate ranking
DB: raw candles, window features, search request/result set
Frontend: workspace messages, SSE updates, top 4 chart cards, collapsed result list
```

A separate Python/FastAPI analysis server is the practical default. Image processing, embeddings, feature extraction, and vector-search experiments would make the Spring API server too heavy.
