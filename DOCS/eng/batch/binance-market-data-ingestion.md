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

`market_data_file` acts as both the discovery result and the ingestion queue. Duplicate file work items are prevented by the unique key on `market_symbol_id + data_type + interval_code + period_type + period_start`.

## Current Job Structure
Binance kline ingestion is split into four Spring Batch Jobs.

```text
discoverMonthlyKlineJob
ingestPendingKlineJob
ingestSingleKlineFileJob
discoverAndIngestKlineJob
```

The existing CLI aliases are kept.

```text
--job=discover-monthly  -> discoverMonthlyKlineJob
--job=ingest-pending    -> ingestPendingKlineJob
--job=ingest-one        -> ingestSingleKlineFileJob
--job=discover-and-ingest -> discoverAndIngestKlineJob
```

Each run is recorded in Spring Batch metadata under the actual Job name. Important inputs such as `requestedJob`, `marketType`, `symbol(s)`, `interval(s)`, and `limit` are also stored as JobParameters.

## Job Responsibilities
### discoverMonthlyKlineJob
Given `market_type + symbols + intervals`, this job reads Binance monthly kline directory listings and discovers existing ZIP files.

Directory listing uses the Binance public data S3 XML listing endpoint, `https://s3-ap-northeast-1.amazonaws.com/data.binance.vision?prefix=data/...`, while actual downloads use `https://data.binance.vision/data/.../*.zip` URLs.

Files that do not already exist in `market_data_file` are inserted with `DISCOVERED` status.

Example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-type=SPOT --symbols=BTCUSDT,ETHUSDT --intervals=5m,1h"
```

Multiple market types are also supported.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT,USD_M_FUTURES --symbols=BTCUSDT,ETHUSDT --intervals=5m,1h"
```

`symbols=ALL` resolves tradable symbols from Binance `exchangeInfo`. Automatic symbol discovery currently supports `SPOT` and `USD_M_FUTURES`; `COIN_M_FUTURES` is not supported yet.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT,USD_M_FUTURES --symbols=ALL --quote-assets=USDT --intervals=3d"
```

When `quote-assets` is omitted, the default is `USDT`.

`intervals=TARGET` means every interval where `kline_interval.enabled=true`.

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=discover-monthly --market-types=SPOT --symbols=ALL --quote-assets=USDT --intervals=TARGET"
```

Before large discovery runs, use a guard such as `--max-symbols=1` to verify the exchangeInfo and listing paths.

### ingestPendingKlineJob
This job selects up to `limit` rows where `market_data_file.status = DISCOVERED` and processes them one file at a time.

Single-file flow:

```text
1. Download ZIP
2. Mark market_data_file as DOWNLOADED
3. Parse CSV
4. Create required monthly kline_candle partitions
5. Upsert candles with JDBC batch
6. Mark as IMPORTED on success or FAILED on error
```

Example:

```text
.\gradlew.bat :weasel-batch:bootRun --args="--job=ingest-pending --limit=100"
```

The initial implementation assumes a single worker. Parallel workers should be added later using a `FOR UPDATE SKIP LOCKED` claim flow.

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

Note: `ingestPendingKlineStep` currently reads the global `DISCOVERED` queue oldest-first. If other pending files already exist, they may be processed before the files discovered in the same run.

## Package Structure
Binance batch code in `weasel-batch` is separated by responsibility.

```text
wcwdfu.weasel.batch.binance.job
  Spring Batch Job/Step configuration, runner, CLI property helper

wcwdfu.weasel.batch.binance.dto
  Job request/result records and discovery result records

wcwdfu.weasel.batch.binance.discovery
  Binance monthly ZIP discovery logic

wcwdfu.weasel.batch.binance.ingestion
  ZIP import, pending queue processing, CSV parsing, candle upsert, partition creation

wcwdfu.weasel.batch.binance.infra
  Binance public data URL builder, directory listing HTTP client, ZIP downloader, exchangeInfo client
```

## Storage Policy
- Avoid per-row JPA writes for historical candle ingestion. Use JDBC batch upsert.
- `kline_candle` is idempotent through the primary key on `market_symbol_id + interval_code + open_time`.
- `kline_candle` is a monthly range partitioned table by `open_time`.
- Required monthly partitions are created before batch insert.
- Downloaded ZIP bytes are not stored in the database. The database stores source URL, storage path, checksum, status, and row counts.

## Current Limits
- `ingestPendingKlineJob` currently processes only `DISCOVERED` files.
- There is no dedicated failed-file retry job yet.
- `symbols=ALL` supports only `SPOT` and `USD_M_FUTURES`. `COIN_M_FUTURES` is not implemented yet.
- `intervals=TARGET` is supported. `intervals=ALL` is intentionally not used because the batch should ingest only target storage intervals.
- ZIP CSV rows are not streamed through a Spring Batch row chunk step yet. The current implementation parses the file inside file-level processing and writes candles with JDBC batch.
- Parallel worker duplicate prevention has not been implemented yet.

## Next Improvements
1. Decide between `retryFailedKlineJob` and `ingest-pending --status=FAILED`.
2. Add file claiming with `FOR UPDATE SKIP LOCKED`.
3. Add `COIN_M_FUTURES symbols=ALL` support.
4. Add optional `startMonth` and `endMonth` discovery filters.
5. If needed, move ZIP CSV import to row-level chunk processing.
