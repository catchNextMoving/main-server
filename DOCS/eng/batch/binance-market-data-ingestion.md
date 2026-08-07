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
Binance kline ingestion and feature generation are split into eight Spring Batch Jobs.

```text
discoverMonthlyKlineJob
ingestPendingKlineJob
ingestSingleKlineFileJob
discoverAndIngestKlineJob
ensureCandlePartitionsJob
aggregateKlineCandlesJob
generateChartWindowFeaturesJob
generateMultiScaleChartWindowFeaturesJob
```

The existing CLI aliases are kept.

```text
--job=discover-monthly  -> discoverMonthlyKlineJob
--job=ingest-pending    -> ingestPendingKlineJob
--job=ingest-one        -> ingestSingleKlineFileJob
--job=discover-and-ingest -> discoverAndIngestKlineJob
--job=ensure-candle-partitions -> ensureCandlePartitionsJob
--job=aggregate-candles -> aggregateKlineCandlesJob
--job=generate-chart-window-features -> generateChartWindowFeaturesJob
--job=generate-multi-scale-chart-window-features -> generateMultiScaleChartWindowFeaturesJob
```

Each run is recorded in Spring Batch metadata under the actual Job name. Important inputs such as `requestedJob`, `marketType`, `symbol(s)`, `interval(s)`, and `limit` are also stored as JobParameters.

## Job Responsibilities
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
This job selects up to `limit` rows where `market_data_file.status = DISCOVERED` and processes them one file at a time.

Before running this job for a date range, prepare the required monthly `kline_candle` partitions with `ensureCandlePartitionsJob`. Ingestion does not create partitions while importing files, so multi-process workers do not compete on partition DDL.

When `statuses` is omitted, the default is `DISCOVERED`. Existing executions therefore keep processing normal pending files.

Single-file flow:

```text
1. Download ZIP
2. Mark market_data_file as DOWNLOADED
3. Parse CSV
4. Upsert candles with JDBC batch
5. Mark as IMPORTED on success or FAILED on error
```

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
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=TARGET --statuses=DISCOVERED --target-month=2026-05 --limit=50000 --claim-size=500"
```

Single-day pending ingestion example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --intervals=TARGET --statuses=DISCOVERED --target-day=2026-05-17 --limit=50000 --claim-size=500"
```

Failed files are retried through the same Job by selecting `statuses=FAILED`; no separate retry Job is needed.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT --symbols=BTCUSDT --intervals=3d --statuses=FAILED --limit=10"
```

In pending ingestion, `symbols=ALL` means no symbol filter. Use `market-types`, `quote-assets`, `intervals`, and `statuses` to scope that run.

`ingestPendingKlineJob` uses `FOR UPDATE SKIP LOCKED` claiming. When the same command runs in multiple processes with `statuses=DISCOVERED`, each process skips rows locked by others and claims different work items.

Use `IMPORTING` as a recovery status only after active workers are stopped, preferably in a single process. `IMPORTING` rows have already left the original claim transaction, so including `IMPORTING` in normal multi-process runs can cause duplicate work unless a separate stale-claim lease is added.

`limit` is the maximum file count for the whole process run, and `claim-size` is the number of files claimed at once. The default `claim-size` is `min(limit, 500)`. Even when `limit` is large, workers repeatedly claim smaller batches so multiple processes can share the queue.

Example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --market-types=SPOT --quote-assets=USDT --intervals=TARGET --statuses=DISCOVERED --limit=5000 --claim-size=500"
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
This job creates derived candles from already stored base candles. The default execution aggregates `5m` candles into `15m` and `30m`, and explicit options can also aggregate supported higher base intervals such as `1h -> 2h,4h,6h,8h,12h` and `1d -> 3d,1w`.

Example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT --quote-assets=USDT --source-interval=5m --target-intervals=15m,30m --start-month=2017-01 --end-month=2026-05"
```

Single-month example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=aggregate-candles --market-types=SPOT --quote-assets=USDT --source-interval=5m --target-intervals=15m,30m --target-month=2026-05"
```

Aggregation is idempotent through the `kline_candle` primary key. It only writes complete target buckets. For example, a `15m` candle is created only when all three source `5m` candles exist, and a `30m` candle is created only when all six source `5m` candles exist.

Daily aggregation uses explicit bucket policies. `3d` buckets are anchored from each symbol's first stored `1d` open time, while `1w` buckets are aligned to UTC Monday 00:00.

### generateChartWindowFeaturesJob
This job precomputes fixed-window chart embeddings from stored `kline_candle` rows into the `chart_window_feature_fixed_*` table family.

The V12 `chart_window_feature_multi_scale` schema is populated by the separate `generateMultiScaleChartWindowFeaturesJob`; this Job remains fixed-window only.

The default window sizes are `12,24,48,72,96,120,144`. The stride is 4 for window size 12, 8 for window size 24, and 12 for every window size from 48 onward. A single size can be selected with `--window-size`, and multiple sizes can be selected with `--window-sizes`.

The target period can be provided with `target-month`, `start-month`/`end-month`, `target-day`, or `start-day`/`end-day`.

Single-month example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-chart-window-features --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --target-month=2026-05"
```

Incremental generation expands the candle read range backward by the largest selected window size for each interval. It still only upserts windows that overlap the requested target period, and window starts are filtered by the fixed stride grid for that symbol and interval. This prevents boundary windows from being missed when new candles are appended month-by-month or day-by-day.

### generateMultiScaleChartWindowFeaturesJob
This separate Job creates historical embeddings for multi-scale retrieval from `kline_candle` into the V12 `chart_window_feature_multi_scale` table.

Defaults:

```text
intervals: 1h,4h,1d,3d,1w
raw-window-sizes: 72,96,120,144
embedding-resolution: 96
feature-version: chart-multi-scale-v1
worker-count: half the CPUs, minimum 1 and maximum 4
stride: 12 for every raw window size
```

Each raw window produces `price_level`, `signed_body_ratio`, `upper_wick_ratio`, and `lower_wick_ratio` per candle, then normalizes them to 96 points and `vector(384)`. Raw size 72 is linearly upsampled, 96 is unchanged, and 120/144 use a uniform time-grid resample with protected structural anchors. Protected anchors include the endpoints, global high and low, the largest return/body/wicks, sufficiently prominent local turns, and points with large perceptual reconstruction error. Anchors are injected near their normalized time positions so salient chart structure survives reduction without abandoning phase alignment. The V12 raw-size-48 partitions remain available for compatibility but are excluded from the default generation set.

For `chart-multi-scale-v1`, the structural-anchor budget is one third of the resolution, or 32 anchors, and the local-turn prominence threshold is 1.5% of the window high-low range. Endpoints and global extrema have highest priority; remaining slots are filled by importance and perceptual reconstruction error. Changing these constants or selection rules requires a new feature version.

Volatility and volume metadata are computed from the original raw window. Windows containing a missing candle interval are rejected. Existing rows with the same natural key and feature version are kept immutable through `ON CONFLICT DO NOTHING`.

Example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-multi-scale-chart-window-features --market-types=SPOT,USD_M_FUTURES --quote-assets=USDT --start-month=2017-01 --end-month=2026-05"
```

Small verification run:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=generate-multi-scale-chart-window-features --market-types=SPOT --symbols=BTCUSDT --intervals=1h --raw-window-sizes=72,144 --target-month=2024-01"
```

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
Binance batch code in `weasel-batch` is separated by responsibility.

```text
wcwdfu.weasel.batch.binance.job
  Spring Batch Job/Step configuration, runner, CLI property helper

wcwdfu.weasel.batch.binance.aggregation
  Derived candle aggregation from stored base intervals

wcwdfu.weasel.batch.binance.dto
  Job request/result records and discovery result records

wcwdfu.weasel.batch.binance.discovery
  Binance monthly ZIP discovery logic

wcwdfu.weasel.batch.binance.ingestion
  ZIP import, pending queue processing, CSV parsing, candle upsert, partition preparation

wcwdfu.weasel.batch.binance.infra
  Binance public data URL builder, directory listing HTTP client, ZIP downloader, exchangeInfo client
```

## Storage Policy
- Avoid per-row JPA writes for historical candle ingestion. Use JDBC batch upsert.
- `kline_candle` is idempotent through the primary key on `market_symbol_id + interval_code + open_time`.
- `kline_candle` is a monthly range partitioned table by `open_time`.
- Required monthly partitions are prepared by `ensureCandlePartitionsJob` before ingestion workers run.
- Derived intervals are generated from base intervals by `aggregateKlineCandlesJob`; derived intervals should not be used as the source for another derived interval when base data is available.
- Downloaded ZIP bytes are not stored in the database. The database stores source URL, storage path, checksum, status, and row counts.

## Current Limits
- `ingestPendingKlineJob` can select file statuses through `statuses`. The default is `DISCOVERED`.
- Failed-file retry is handled through `--statuses=FAILED` rather than a separate Job.
- `symbols=ALL` supports only `SPOT` and `USD_M_FUTURES`. `COIN_M_FUTURES` is not implemented yet.
- `intervals=TARGET` is supported and resolves to `5m,1h,1d` for batch ingestion. `intervals=ALL` is intentionally not used because the batch should ingest only target storage intervals.
- ZIP CSV rows are not streamed through a Spring Batch row chunk step yet. The current implementation parses the file inside file-level processing and writes candles with JDBC batch.
- Parallel workers avoid duplicate work through DB claiming, but the batch does not use an internal thread pool yet.
- `aggregateKlineCandlesJob` supports fixed-duration interval aggregation from stored base intervals, including `5m -> 15m,30m`, `1h -> 2h,4h,6h,8h,12h`, and `1d -> 3d,1w`.

## Next Improvements
1. Add `COIN_M_FUTURES symbols=ALL` support.
2. Add optional `startMonth` and `endMonth` discovery filters.
3. If needed, move ZIP CSV import to row-level chunk processing.
