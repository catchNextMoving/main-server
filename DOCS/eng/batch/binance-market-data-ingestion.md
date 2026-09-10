# Binance Market Data Ingestion

## Purpose
Collect historical Binance kline/candle data from public ZIP files, normalize it, and store it for chart similarity search.

The current priority is ZIP-based historical backfill, not realtime WebSocket ingestion.

## Runtime Owner
The ingestion pipeline belongs to `weasel-batch`.

Market symbols, source file records, candle entities, and repositories live in `weasel-core` because they are shared by the API and batch modules.

## Work Unit
One `market_data_file` row represents one Binance ZIP file ingestion work item.

Example:

```text
BINANCE / SPOT / BTCUSDT / KLINES / 1h / MONTHLY / 2024-01-01
```

The row moves through these statuses.

```text
DISCOVERED -> DOWNLOADED -> IMPORTING -> IMPORTED
                                      -> FAILED
```

Status meanings:

```text
DISCOVERED : ZIP was found during discovery and has not been ingested yet.
DOWNLOADED : ZIP download completed, but database ingestion has not completed yet.
IMPORTING  : a worker has claimed the row and is ingesting it.
IMPORTED   : ZIP parsing and kline_candle upsert completed successfully.
FAILED     : download, parse, or upsert failed. Check error_message before retry.
SKIPPED    : reserved skip state; not normally used by monthly candle ingestion.
```

`market_data_file` acts as both the discovery result and the ingestion queue. Duplicate file work items are prevented by the unique key on `market_symbol_id + data_type + interval_code + period_type + period_start`.

## Current Job Structure
Binance kline ingestion, feature generation, audit, and recovery are split into eleven Spring Batch Jobs.

```text
discoverMonthlyKlineJob
ingestPendingKlineJob
ingestSingleKlineFileJob
discoverAndIngestKlineJob
ensureCandlePartitionsJob
aggregateKlineCandlesJob
generateChartWindowFeaturesJob
runDailyMarketDataPipelineJob
runManualDailyMarketDataPipelineJob
auditHistoricalBinanceDayJob
runHistoricalMonthRecoveryJob
```

The supported CLI aliases are:

```text
--job=discover-monthly  -> discoverMonthlyKlineJob
--job=ingest-pending    -> ingestPendingKlineJob
--job=ingest-one        -> ingestSingleKlineFileJob
--job=discover-and-ingest -> discoverAndIngestKlineJob
--job=ensure-candle-partitions -> ensureCandlePartitionsJob
--job=aggregate-candles -> aggregateKlineCandlesJob
--job=generate-chart-window-features -> generateChartWindowFeaturesJob
--job=run-daily-pipeline -> runDailyMarketDataPipelineJob
--job=run-manual-daily-pipeline -> runManualDailyMarketDataPipelineJob
--job=audit-historical-day -> auditHistoricalBinanceDayJob
--job=run-historical-month-recovery -> runHistoricalMonthRecoveryJob
```

Each run is recorded in Spring Batch metadata under the actual Job name. Important inputs such as `requestedJob`, `marketType`, `symbol(s)`, `interval(s)`, and `limit` are also stored as JobParameters.

## Job Responsibilities
### runDailyMarketDataPipelineJob
This coordinator plans the previous UTC day and existing incomplete dates oldest first. When there is planned work, its
preparation phase synchronizes the Binance `exchangeInfo` catalog and lifecycle events, freezes the expected-file
manifest, and checks the official daily ZIP and CHECKSUM objects. `sync-symbols` and `check-daily-source` are not exposed
as standalone Jobs. Ready symbols independently run `ingestion -> derived-candle aggregation -> fixed-window feature
generation` through one reusable fixed four-worker pool.
The Job uses a PostgreSQL advisory lock to prevent a second coordinator process. A failed stage resumes on the next
external run and becomes terminal `RETRY_EXHAUSTED` at the per-run failure limit, which defaults to three.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=run-daily-pipeline --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=TARGET"
```

### discoverMonthlyKlineJob
Given `market_type + symbols + intervals`, this job reads Binance monthly kline directory listings and discovers existing ZIP files.

Directory listing uses the Binance public data S3 XML listing endpoint, `https://s3-ap-northeast-1.amazonaws.com/data.binance.vision?prefix=data/...`, while actual downloads use `https://data.binance.vision/data/.../*.zip` URLs.

Files that do not already exist in `market_data_file` are inserted with `DISCOVERED` status.

Optional `target-month` restricts discovery to one month, and `start-month`/`end-month` restrict discovery to an inclusive month range. When a month filter is provided, the Binance listing request uses each exact monthly ZIP key prefix instead of scanning the whole symbol/interval directory.

Optional `target-day` and `start-day`/`end-day` use Binance daily ZIP files and store `market_data_file.period_type = DAILY`.

Example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-type=SPOT --symbols=BTCUSDT,ETHUSDT --intervals=5m,1h"
```

Multiple market types are also supported.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT,USD_M_FUTURES --symbols=BTCUSDT,ETHUSDT --intervals=5m,1h"
```

`symbols=ALL` resolves tradable symbols from Binance `exchangeInfo`. Automatic symbol discovery currently supports `SPOT` and `USD_M_FUTURES`; `COIN_M_FUTURES` is not supported yet.

For `USD_M_FUTURES`, automatic discovery keeps only `contractType=PERPETUAL`. Quarterly delivery contracts such as `BTCUSDT_260626` are intentionally excluded.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT,USD_M_FUTURES --symbols=ALL --quote-assets=USDT --intervals=3d"
```

When `quote-assets` is omitted, the default is `USDT`.

`intervals=TARGET` is the batch ingestion target set: `5m,1h,1d`. Other chart intervals should be derived from these base intervals by a later aggregation flow.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT --symbols=ALL --quote-assets=USDT --intervals=TARGET"
```

Before large discovery runs, use a guard such as `--max-symbols=1` to verify the exchangeInfo and listing paths.

Single-month discovery example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT,USD_M_FUTURES --symbols=ALL --quote-assets=USDT --intervals=TARGET --target-month=2026-05"
```

Single-day discovery example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT,USD_M_FUTURES --symbols=ALL --quote-assets=USDT --intervals=TARGET --target-day=2026-05-17"
```

### ingestPendingKlineJob
This job selects up to `limit` rows that match the configured statuses and retry guards, then processes them one file at a time.

Before running this job for a date range, prepare the required monthly `kline_candle` partitions with `ensureCandlePartitionsJob`. Ingestion does not create partitions while importing files, so multi-process workers do not compete on partition DDL.

When `statuses` is omitted, the default is `DISCOVERED,FAILED`. Only failed files whose retry time has arrived and whose
maximum attempt count is not exhausted are eligible. Pass `--statuses` to restrict processing to one state.

Single-file flow:

```text
1. Download ZIP
2. Verify the official checksum and mark market_data_file as DOWNLOADED
3. Parse and validate CSV
4. Collapse only identical candle rows that share an open time; reject conflicting duplicates
5. Upsert candles with JDBC batch
6. Mark as IMPORTED on success or FAILED on error and preserve source/imported/deduplicated row counts
```

Forward gaps aligned to the source interval are accepted and recorded in `ingestion_warning_message`,
including when no rows were deduplicated. Deduplication requires a warning; empty or whitespace-only warnings
are rejected. Out-of-order or misaligned open times still fail ingestion. Derived candles require complete
source buckets, and feature windows spanning a gap are skipped.

Example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --limit=100"
```

The queue selection can be scoped by market type, symbol, quote asset, interval, and status.
It can also be scoped with `target-month`, `start-month`/`end-month`, `target-day`, or `start-day`/`end-day`, which filters `market_data_file.period_type` and `market_data_file.period_start`.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT --symbols=BTCUSDT --intervals=3d --statuses=DISCOVERED --limit=10"
```

Single-month pending ingestion example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=TARGET --statuses=DISCOVERED --target-month=2026-05 --limit=50000 --claim-size=1"
```

Single-day pending ingestion example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=TARGET --statuses=DISCOVERED --target-day=2026-05-17 --limit=50000 --claim-size=1"
```

Failed files are retried through the same Job by selecting `statuses=FAILED`; no separate retry Job is needed.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT --symbols=BTCUSDT --intervals=3d --statuses=FAILED --limit=10"
```

In pending ingestion, `symbols=ALL` means no symbol filter. Use `market-types`, `quote-assets`, `intervals`, and `statuses` to scope that run.

`ingestPendingKlineJob` uses `FOR UPDATE SKIP LOCKED` claiming. When the same command runs in multiple processes with `statuses=DISCOVERED`, each process skips rows locked by others and claims different work items.

Do not select `IMPORTING` explicitly. A stale `IMPORTING` row is reclaimed automatically after its lease expires.
The default lease is 10 minutes, and claim tokens plus optimistic locking prevent a previous worker from overwriting
the state written by a newer owner.

`limit` is the maximum file count for the whole process run, and `claim-size` is the number of files claimed at once.
The default and current recommended `claim-size` are `1`. A worker processes a claimed group synchronously, so a large
claim can let later files exhaust the 10-minute lease before processing starts. Multiple processes share the queue by
repeatedly claiming one file with `FOR UPDATE SKIP LOCKED`.

Example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT --quote-assets=USDT --intervals=TARGET --statuses=DISCOVERED --limit=5000 --claim-size=1"
```

For large ingestion, first create the queue with `discover-monthly`, then run the `ingest-pending` command above from multiple terminals or server processes.

### ensureCandlePartitionsJob
This job prepares monthly `kline_candle` partitions for an inclusive month range. It is intended to run once in a single process before large multi-process ingestion.
Partition bounds use the existing KST calendar-month convention, such as `2026-07-01 00:00:00+09`.
Existing partitions are not modified by this job.

Example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ensure-candle-partitions --start-month=2017-01 --end-month=2026-05"
```

Single-month example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ensure-candle-partitions --target-month=2026-05"
```

After this job succeeds, ingestion workers can insert candles for that period without running `CREATE TABLE ... PARTITION OF ...` during import.

### aggregateKlineCandlesJob
This job creates derived candles from already stored base candles. The default execution aggregates `5m` candles into `15m` and `30m`, and explicit options can also aggregate supported higher base intervals such as `1h -> 2h,4h,6h,8h,12h` and `1d -> 3d,1w,1M,1y`.

Example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT --quote-assets=USDT --source-interval=5m --target-intervals=15m,30m --start-month=2017-01 --end-month=2026-05"
```

Single-month example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT --quote-assets=USDT --source-interval=5m --target-intervals=15m,30m --target-month=2026-05"
```

Aggregation is idempotent through the `kline_candle` primary key. Minute, hourly, and three-day aggregation only writes complete target buckets. For example, a `15m` candle is created only when all three source `5m` candles exist, and a `30m` candle is created only when all six source `5m` candles exist.

Daily aggregation uses explicit bucket policies. `3d` buckets are anchored from each symbol's first stored `1d` open time, while `1w` buckets are aligned to UTC Monday 00:00.

Monthly and yearly buckets start on the first day of each UTC month/year. Weekly/monthly/yearly candles are stored as soon as a completed daily candle exists and recomputed across the whole affected period. Only periods containing every daily candle have `is_complete=true`; feature generation reads complete candles only. See [calendar candle backfill](calendar-candle-backfill.md) for migration and execution details.

### generateChartWindowFeaturesJob
This job precomputes fixed-window chart embeddings from stored `kline_candle` rows into the `chart_window_feature_fixed_*` table family.

V12 adds the `chart_window_feature_multi_scale` storage schema for raw window sizes `48,72,96,120,144`, normalized to resolution 96 and stored as `vector(384)`. It uses interval and raw-window leaf partitions with an L2 HNSW index on each leaf. Multi-scale generation is not implemented yet, so this job remains fixed-window only.

The default intervals are `5m,15m,30m,1h,4h,1d,3d,1w`, and the default window sizes are `12,24,48,72,96,120,144`. Short intervals `5m,15m,30m` are limited to Binance BTCUSDT and ETHUSDT spot and USD-M perpetual listings and to window sizes through 144. Extended sizes `168,192,216,240` are limited to `1d,3d,1w` and run only when explicitly selected. The stride is 4 for window size 12, 8 for window size 24, and 12 for every window size from 48 onward. A single size can be selected with `--window-size`, and multiple sizes can be selected with `--window-sizes`.

The target period can be provided with `target-month`, `start-month`/`end-month`, `target-day`, or `start-day`/`end-day`.

Single-month example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-chart-window-features --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --target-month=2026-05"
```

Incremental generation expands each internal candle read range on both sides by the largest selected window size for that interval, while never reading past the overall request end. It still only writes windows owned by the requested target period, and window starts are filtered by the fixed stride grid for that symbol and interval. This prevents boundary windows from being missed when new candles are appended month-by-month or day-by-day.

Long requests are processed as UTC-month ranges so candle and feature lists stay bounded. On rerun, a symbol/interval/window-size/month group is skipped only when its ordered `(window_start_time, window_end_time)` keys exactly match the newly calculated keys; otherwise that range is replaced transactionally.

Explicit extended-window example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-chart-window-features --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=1d,3d,1w --window-sizes=168,192,216,240 --start-month=2017-01 --end-month=2026-05"
```

Binance windows must have contiguous candle open times at the selected interval. A window containing a missing candle is not embedded.

### ingestSingleKlineFileJob
This job imports one specific ZIP file. It is intended for debugging, verification, and manual recovery.

Example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-one --market-type=SPOT --symbol=BTCUSDT --interval=1h --period-type=DAILY --period-start=2024-01-01"
```

The older `binance.ingestion.*` prefixed arguments remain compatible.

### discoverAndIngestKlineJob
Convenience Job for CLI usage. It runs `discoverMonthlyKlineStep` first, then runs `ingestPendingKlineStep`.

Given symbols and intervals, it discovers available monthly ZIP files and immediately ingests up to `limit` pending files.

Example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-and-ingest --market-type=SPOT --symbols=BTCUSDT --intervals=3d --limit=1"
```

Automatic symbol discovery and target intervals can be used together.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-and-ingest --market-types=SPOT --symbols=ALL --quote-assets=USDT --intervals=TARGET --max-symbols=1 --limit=1"
```

Note: `ingestPendingKlineStep` reads oldest-first inside the selected filters. Without filters, the whole `DISCOVERED` queue is selected, so older pending files from other targets may be processed first.

## Package Structure
Each batch use case owns its Job/Step configuration, listeners, requests/results, and execution flow.
Processing capabilities reused by multiple batches remain separate. The base package is `wcwdfu.weasel.batch`.

| Package | Responsibility |
| --- | --- |
| `binance.daily` | Automatic/manual daily execution, source readiness, catalog coordination, execution history/state, retries, and workers |
| `binance.recovery` | Historical monthly manifest, recovery Job/Step/listener, per-symbol resumption, and failure isolation |
| `binance.audit` | Historical daily audit Job/Step and database candle-presence queries |
| `binance.importing` | Source discovery, pending-file claims/import, single-file import, and discovery-then-import Job/Step configuration |
| `binance.ingestion` | Shared single-ZIP parsing, validation, and candle upsert |
| `binance.aggregation` | Derived-candle service/policy and standalone aggregation Job/Step |
| `binance.partition` | Shared candle partition preparation and standalone partition Job/Step |
| `binance.catalog` | Symbol observation/persistence, market symbol resolution, and related inputs/results |
| `binance.infra` | Binance archive/exchangeInfo HTTP access, URL construction, downloads, and file cleanup |
| `binance.infra.lock` | Shared PostgreSQL advisory lock implementation and lock keys |
| `binance.manual` | Shared manual-request state transitions and execution outcome interpretation |
| `binance.config`, `binance.period` | Shared CLI configuration parsing and period filters |
| `binance.launch` | CLI command selection, JobParameters, and application launch entry point |
| `search.feature` | Feature service/policy/requests/results and standalone feature Job/Step |

Dependency rules:

- Requests/results belong to their owning capability, even when another batch uses them. There is no shared `dto` package.
- `daily`, `recovery`, `audit`, and `importing` do not call each other's execution flows. They reuse capabilities such as
  `ingestion`, `aggregation`, `catalog`, `partition`, and `search.feature`.
- Shared capabilities do not depend on their batch callers or `launch`. `BatchPackageBoundaryTest` checks these import
  directions. Types shared only within this batch module stay out of `weasel-core`.
- `daily` owns the transaction combining symbol updates, source manifest creation, and lifecycle event recording.
  `catalog` does not know daily execution state.
- `manual` owns persisted request state. Factories in `daily` and `recovery` convert stored requests into use-case inputs
  inside read-only transactions.
- Existing monthly discovery commands also support daily periods, so `importing` is not restricted to monthly data.
- Job/Step names and ordering, CLI options, and observation metric/JobParameters keys are operational contracts independent
  of package location. `BatchInfrastructureConfigurationTest` checks registration names and Step ordering for all 11 Jobs.

### Internal Use-Case Packages

Use-case roots contain requests/results shared by multiple stages. Configuration and implementation live under these responsibilities:

```text
binance.recovery
|-- HistoricalMonthRecoveryRequest / HistoricalMonthRecoveryResult
|-- job          # Job/Step configuration, manual listener and request factory (4 files)
|-- manifest     # Source checks, target registration, manifest and registration result (4 files)
`-- execution    # Recovery flow, file claims/summaries, state transitions and target (5 files)

binance.daily
|-- DailyMarketDataCoordinatorRequest / DailyMarketDataCoordinatorResult
|-- DailyMarketDataPipelineRequest / DailyMarketDataPipelineResult
|-- job          # Job/Step configuration, automatic/manual listeners and request factory (6 files)
|-- coordination # Target-day planning, daily coordination and execution history (3 files)
|-- preparation  # Source readiness, catalog synchronization and source manifest preparation (9 files)
`-- execution    # Per-symbol processing, file claims/summaries, state transitions and workers (8 files)
```

Dependencies point from `job` to `coordination`, `execution`, and `preparation`, and from `recovery.job` to
`recovery.execution` and `recovery.manifest`. Skipping a stage is allowed; lower-level processing does not depend
on its caller's configuration or coordination. `BatchPackageBoundaryTest` also checks these internal directions.

File claims/summaries and stage transitions jointly implement per-symbol execution and stay together in `execution`.
Internal records such as `FileSummary`, `Target`, and `TaskRegistration` remain package-private beside their implementations.
Do not split them again merely by technical type, such as services versus DTOs.

### Other Capability Internals

| Capability | Internal responsibilities |
| --- | --- |
| `binance.infra` | `archive`: listings, availability and URLs / `download`: ZIP download and cleanup / `exchange`: exchangeInfo / `lock`: database locks |
| `binance.importing` | `job`: configuration / `discovery`: source discovery and its request/result / `pending`: queue claims/import and its request/result |
| `binance.ingestion` | Root: ingestion entry service and request/result / `parsing`: ZIP parser and candle / `validation`: validation, duplicates and continuity results / `persistence`: candle storage |
| `binance.catalog` | Root: shared symbol information / `observation`: exchange symbol observations and input/result / `persistence`: symbol resolution, updates and change results |
| `binance.aggregation` | Root: request/result / `job`: configuration / `execution`: aggregation service, bucket policy and SQL |
| `binance.audit` | Root: request/results / `job`: configuration / `execution`: missing-data checks and candle presence queries |
| `binance.partition` | Root: partition manager and input/result / `job`: standalone configuration |
| `search.feature` | Root: generation request/result / `job`: configuration / `generation`: service, policy, calculation, storage and internal types |

The ingestion entry service coordinates parsing, validation, and persistence; Jobs compose discovery and pending import.
Lower-level implementations do not depend on `job`. Requests/results stay with their owning capability without a shared DTO package.
Feature calculators, writers, and internal types stay together within generation to preserve package-private access.
The small, focused `config`, `period`, `manual`, `launch`, and existing `infra.lock` packages are not subdivided further.

## Storage Policy
- Avoid per-row JPA writes for historical candle ingestion. Use JDBC batch upsert.
- `kline_candle` is idempotent through the primary key on `market_symbol_id + interval_code + open_time`.
- `kline_candle` is a monthly range partitioned table by `open_time`.
- Required monthly partitions are prepared by `ensureCandlePartitionsJob` before ingestion workers run.
- Derived intervals are generated from base intervals by `aggregateKlineCandlesJob`; derived intervals should not be used as the source for another derived interval when base data is available.
- Downloaded ZIP bytes are not stored in the database and the local file is deleted after the candle import commits. The database stores source URL, checksum, file size, status,
  source/imported/deduplicated row counts, and an ingestion warning for collapsed identical rows or accepted source gaps.

## Current Limits
- `ingestPendingKlineJob` can select file statuses through `statuses`. The default is `DISCOVERED,FAILED`, with retry time
  and maximum-attempt guards applied to failed files.
- Failed-file retry is handled through `--statuses=FAILED` rather than a separate Job.
- `symbols=ALL` supports only `SPOT` and `USD_M_FUTURES`. `COIN_M_FUTURES` is not implemented yet.
- `intervals=TARGET` is supported and resolves to `5m,1h,1d` for batch ingestion. `intervals=ALL` is intentionally not used because the batch should ingest only target storage intervals.
- ZIP CSV rows are not streamed through a Spring Batch row chunk step yet. The current implementation parses the file inside file-level processing and writes candles with JDBC batch.
- Monthly ingestion workers avoid duplicate work through DB claiming and do not use an internal thread pool. The daily
  pipeline uses one reusable fixed four-worker thread pool to process different symbols.
- `aggregateKlineCandlesJob` supports fixed-duration and calendar aggregation from stored base intervals, including `5m -> 15m,30m`, `1h -> 2h,4h,6h,8h,12h`, and `1d -> 3d,1w,1M,1y`.

## Next Improvements
1. Add `COIN_M_FUTURES symbols=ALL` support.
2. Add optional `startMonth` and `endMonth` discovery filters.
3. If needed, move ZIP CSV import to row-level chunk processing.
