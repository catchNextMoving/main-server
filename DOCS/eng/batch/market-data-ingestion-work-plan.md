# Market Data Ingestion Work Plan

## Purpose
Define the current work direction for large-scale Binance historical chart data ingestion.

This document focuses on priority and operation strategy rather than implementation details. Schema and candle policy are covered by `DOCS/eng/market`, and batch implementation details are covered by `DOCS/eng/batch/binance-market-data-ingestion.md`.

## Current Decisions
- Realtime WebSocket ingestion is lower priority.
- ZIP-based historical backfill is the first ingestion path.
- Large historical backfill should use `monthly` ZIP files first.
- `daily` ZIP files drive the automated daily pipeline; monthly ZIP files remain the efficient historical backfill path.
- Avoid downloading all historical data only through `daily` ZIP files because that creates too many files.
- Users should not have to provide a date range every time.
- Internally, ingestion plans are created at the Binance ZIP file level, monthly or daily.
- `market_data_file` is used as both the ingestion plan table and the work queue.
- Monthly `kline_candle` partitions are prepared by a dedicated single-process partition job before multi-process ingestion.

## Target Intervals
The currently stored intervals are:

```text
5m, 15m, 30m
1h, 2h, 4h, 6h, 8h, 12h
1d, 3d
1w, 1M, 1y
```

The minimum stored minute interval is `5m`. `1m` is not currently a target.

Intervals are managed through the `kline_interval` reference table so more intervals can be added later.

For batch backfill, `intervals=TARGET` currently resolves only to:

```text
5m, 1h, 1d
```

Other intervals remain supported by the backend schema, but the ingestion target set is intentionally smaller so derived intervals can be built from base data later.

Derived interval policy:

```text
5m -> 15m, 30m
1h -> 2h, 4h, 6h, 8h, 12h
1d -> 3d, 1w, 1M, 1y
```

Derived intervals should be built directly from the stored base interval, not from another derived interval. For example, `30m` should be generated from `5m`, not from `15m`.

## Storage Policy
- `kline_candle` is monthly partitioned by `open_time`.
- Each monthly partition stores all market types, symbols, and intervals together.
- A candle is identified by:

```text
market_symbol_id + interval_code + open_time
```

- `kline_candle` does not have a separate bigint surrogate id.
- `market_data_file` references `market_symbol_id` and records ingestion status at ZIP file granularity.

## Current Implementation State
### Candle Aggregation
The first derived-candle job is implemented as `aggregateKlineCandlesJob`, exposed through `--job=aggregate-candles`.

Default operation:

```text
5m -> 15m,30m
```

Explicit options can also aggregate:

```text
1h -> 2h,4h,6h,8h,12h
1d -> 3d,1w,1M,1y
```

Minute, hourly, and three-day buckets require complete source data. Weekly/monthly/yearly buckets are stored once a completed daily candle exists; full-period recomputation and upsert keep reruns idempotent. Search features use complete candles only. See [calendar candle policy](calendar-candle-backfill.md).

### Single ZIP Ingestion
The flow for downloading one specific `market_type + symbol + interval + period_type + period_start` ZIP and upserting it into `kline_candle` is implemented.

This flow is now separated as `ingestSingleKlineFileJob`, and it is executed from CLI with `--job=ingest-one`.

### Monthly Discovery
Given `market_types + symbols + intervals`, the batch reads Binance monthly kline directory listings and inserts existing ZIP files into `market_data_file` with `DISCOVERED` status.

This flow is separated as `discoverMonthlyKlineJob`, and it is executed from CLI with `--job=discover-monthly`.

Expected execution shape:

```text
--job=discover-monthly
--market-type=SPOT
--symbols=BTCUSDT,ETHUSDT
--intervals=5m,1h
```

The discovery input can also resolve a large target universe:

```text
--job=discover-monthly
--market-types=SPOT,USD_M_FUTURES
--symbols=ALL
--quote-assets=USDT
--intervals=TARGET
```

- `symbols=ALL` resolves currently tradable symbols from Binance `exchangeInfo`.
- `quote-assets` filters the resolved symbols and defaults to `USDT`.
- `intervals=TARGET` resolves the batch target set: `5m,1h,1d`.
- `max-symbols` can be used as a guard for small verification runs.
- Automatic `symbols=ALL` currently supports `SPOT` and `USD_M_FUTURES`; `COIN_M_FUTURES` remains a later extension.

### Pending Ingestion
The batch reads up to `limit` ingestion plans that match the configured statuses and retry guards, then downloads, parses,
and upserts each file.

Before multi-process ingestion, run `ensure-candle-partitions` for the required month range. Import workers do not create partitions during file import.

This flow is separated as `ingestPendingKlineJob`, and it is executed from CLI with `--job=ingest-pending`.

Expected execution shape:

```text
--job=ingest-pending
--limit=100
```

Pending selection can be scoped by `market-types`, `symbols`, `quote-assets`, `intervals`, and `statuses`. The default
`statuses` value is `DISCOVERED,FAILED`; failed files must also satisfy the retry-time and maximum-attempt guards. Use
`--statuses=FAILED` when a run should target only failed files.

`ingest-pending` uses `FOR UPDATE SKIP LOCKED` claiming, so multiple processes running the same command claim different
`market_data_file` rows. The default and recommended `claim-size` are `1` because each worker processes claimed files
synchronously and the default ingestion lease is 10 minutes. Stale `IMPORTING` rows are reclaimed automatically.

## Current Batch Job Structure
The Binance kline batch is split into dedicated Spring Batch Jobs.

```text
discoverMonthlyKlineJob
ingestPendingKlineJob
ingestSingleKlineFileJob
discoverAndIngestKlineJob
ensureCandlePartitionsJob
aggregateKlineCandlesJob
generateChartWindowFeaturesJob
syncBinanceSymbolCatalogJob
checkDailyKlineSourceJob
runDailyMarketDataPipelineJob
```

Each Job is recorded in Spring Batch metadata under its own Job name. Key CLI inputs are also recorded as JobParameters.

`discoverAndIngestKlineJob` is a convenience Job for CLI usage. It runs the discovery step and then the pending ingestion step.

## Current Package Structure
The Binance package in `weasel-batch` is separated by responsibility.

```text
binance.job
binance.dto
binance.aggregation
binance.discovery
binance.ingestion
binance.infra
binance.pipeline
search.feature
```

`dto` contains request/result records. `aggregation` creates derived candles from stored base candles, `discovery` creates
ingestion plans, synchronizes the symbol catalog, and records UTC target-day lifecycle events; `ingestion` imports ZIP
files and handles pending files, and `infra`
handles Binance public data HTTP access and URL construction. `pipeline` coordinates daily per-symbol work with a fixed
four-worker pool, and `search.feature` generates fixed-window features.

## WebSocket Position
WebSocket-based realtime ingestion is intentionally outside the current implementation and operation plan. The automated
scope is the official Binance daily ZIP, database ingestion, derived-candle aggregation, and fixed-window feature generation.

## Operation Mode
Daily ingestion is implemented through `run-daily-pipeline`. It synchronizes the Binance symbol catalog, checks source
availability, ingests each ready symbol, aggregates derived candles, and generates fixed-window features. Source absence
and HTTP check failure are separate states, and one symbol does not block ready symbols.

The administrator-only APIs for daily state, execution history, current symbol lifecycle, and UTC target-day events are
implemented. The frontend dashboard is being renewed against this final contract. Automatic polling, forced batch
execution, and manual recovery of terminal `STALE` or `RETRY_EXHAUSTED` work are not included yet. The production host
scheduler and single-instance service configuration remain deferred until the on-premises server is available.
The frontend-facing contract is documented in `DOCS/eng/batch/daily-binance-batch-admin.md`.

## Next Work
Nearest next work:

1. Complete failure-injection, stage-resume, and multi-process exclusion E2E checks.
2. Synchronize the frontend with execution/target snapshots, current lifecycle, target-day events, `checkErrorMessage`,
   `deduplicatedRowCount`, and `ingestionWarningMessage`.
3. Add administrator-triggered execution and explicit recovery for terminal work.
4. Configure systemd and single-instance execution when the on-premises server is available.
5. Add `COIN_M_FUTURES symbols=ALL` support.
6. If needed, move ZIP CSV import to row-level chunk processing.
