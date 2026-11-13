# Shared Processing Capabilities

[Blueprint](00-blueprint.md) · [Daily](01-daily.md) · [Recovery/importing/audit](02-recovery-importing-audit.md)

## Data path

```mermaid
flowchart LR
  ZIP["Official ZIP + CHECKSUM"] --> Download["infra.download: SHA-256"]
  Download --> Parse["ingestion.parsing"]
  Parse --> Validate["ingestion.validation"]
  Validate --> Persist["ingestion.persistence: candle upsert"]
  Persist --> Aggregate["aggregation: base → derived"]
  Aggregate --> Features["search.feature: complete windows"]
```

The daily/monthly pipelines or standalone Jobs invoke aggregation and feature generation. The single-ZIP ingestion service does not directly invoke those later stages.

## Ownership

- Ingestion completes one file import. Exact duplicates are collapsed; interval-aligned forward gaps are recorded as warnings. Conflicting duplicates, backwards timestamps, and invalid time ranges fail. Successful commit is followed by local ZIP cleanup.
- Aggregation derives candles directly from base intervals. UTC calendar buckets and completeness differ from the KST month boundaries of physical storage partitions. See [calendar policy](../calendar-candle-backfill.md).
- Partition prepares storage, including expanded bucket periods touched by daily-derived recomputation.
- Catalog separates observation and persistence; daily owns daily-run coordination.
- Infrastructure implements source HTTP, downloads, exchangeInfo, and locks. It can accept request types owned by other shared capabilities; these packages are not all independent layers.
- Feature generation uses continuous windows of complete candles. Policy, calculation, and persistence remain in generation. A single-symbol request runs synchronously; multi-symbol standalone runs use bounded workers and split work by UTC month.

## Persistence and reruns

| Stage | Output | Rerun behavior |
| --- | --- | --- |
| Source ingestion | kline_candle / market_data_file | File state, source_file_id row counts, candle-key upsert |
| Aggregation | kline_candle | Recompute/upsert buckets, including is_complete |
| Features | chart_window_feature_fixed_* | Compare window keys by symbol/interval/window/month, then replace the range |

Exact window-key equality skips calculation; this alone does not guarantee feature recalculation after candle value changes. The current Job generates fixed-window features; a multi-scale table does not imply a multi-scale generator.

## Class responsibilities

### batch.binance.aggregation.execution

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [KlineCandleAggregationBucketPolicy](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/execution/KlineCandleAggregationBucketPolicy.kt) | enum · package-private | Selects epoch, UTC week/month/year, or first-source anchors and completeness expressions. |
| [KlineCandleAggregationService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/execution/KlineCandleAggregationService.kt) | class · public | Validates interval pairs and coordinates aggregation SQL by symbol and target interval. |
| [KlineCandleAggregationSql](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/execution/KlineCandleAggregationSql.kt) | class · package-private | Builds bucket aggregation/upsert SQL for OHLCV, trade counts, and completeness. |

### batch.binance.aggregation.job

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [CandleAggregationJobConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/job/CandleAggregationJobConfig.kt) | class · public | Registers the standalone derived-candle Job. |
| [CandleAggregationStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/job/CandleAggregationStepConfig.kt) | class · public | Parses aggregation input, calls the service, and records affected rows. |

### batch.binance.aggregation

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [KlineCandleAggregationRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/KlineCandleAggregationRequest.kt) | record · public | Defines scope, source/target intervals, and aggregation period. |
| [KlineCandleAggregationResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/aggregation/KlineCandleAggregationResult.kt) | record · public | Returns affected aggregated candle rows. |

### batch.binance.catalog

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceSymbolInfo](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/BinanceSymbolInfo.kt) | record · public | Carries symbol, asset, and status data shared by exchangeInfo and ingestion. |

### batch.binance.catalog.observation

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceSymbolCatalogObservation](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/observation/BinanceSymbolCatalogObservation.kt) | record · public | Carries observed symbols and timestamp for a market. |
| [BinanceSymbolCatalogObservationService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/observation/BinanceSymbolCatalogObservationService.kt) | class · public | Queries exchangeInfo and produces per-market catalog observations. |
| [BinanceSymbolCatalogSyncRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/observation/BinanceSymbolCatalogSyncRequest.kt) | record · public | Defines observed markets, quote assets, and missing-observation policy. |

### batch.binance.catalog.persistence

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceMarketSymbolResolver](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/persistence/BinanceMarketSymbolResolver.kt) | class · public | Finds or creates symbols for current or historical sources. |
| [BinanceSymbolCatalogSyncResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/persistence/BinanceSymbolCatalogSyncResult.kt) | record · public | Summarizes catalog changes and lifecycle candidates. |
| [BinanceSymbolCatalogWriter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/persistence/BinanceSymbolCatalogWriter.kt) | class · public | Persists catalog status, missing observations, and status history and returns lifecycle candidates. |
| [BinanceSymbolLifecycleEventCandidate](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/catalog/persistence/BinanceSymbolLifecycleEventCandidate.kt) | record · public | Carries a catalog change candidate for daily event recording. |

### batch.binance.infra.archive

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceHistoricalArchiveClient](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/archive/BinanceHistoricalArchiveClient.kt) | class · public | Paginates historical monthly symbol catalogs and checks daily/monthly ZIP objects. |
| [BinanceKlineFile](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/archive/BinanceKlineFile.kt) | record · public | Carries a discovered source file period and URL. |
| [BinanceKlineFileAvailability](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/archive/BinanceKlineFileAvailability.kt) | record · public | Represents ZIP/CHECKSUM availability and combined readiness. |
| [BinancePublicDataClient](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/archive/BinancePublicDataClient.kt) | class · public | Lists daily/monthly files and checks daily ZIP/CHECKSUM readiness. |
| [BinancePublicDataUrlBuilder](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/archive/BinancePublicDataUrlBuilder.kt) | class · public | Builds listing and ZIP URLs for a market, period, symbol, and interval. |

### batch.binance.infra.download

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceDownloadedFileCleanupService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/download/BinanceDownloadedFileCleanupService.kt) | class · public | Schedules downloaded-file cleanup after database commit. |
| [BinanceZipDownloader](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/download/BinanceZipDownloader.kt) | class · public | Downloads ZIP/CHECKSUM, verifies SHA-256, and publishes the temporary file to its final path. |
| [DownloadedBinanceFile](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/download/DownloadedBinanceFile.kt) | record · public | Carries downloaded path, size, checksum, and file metadata. |

### batch.binance.infra.exchange

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceExchangeInfoClient](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/exchange/BinanceExchangeInfoClient.kt) | class · public | Parses exchange symbols and applies market, quote-asset, and perpetual-contract filtering. |

### batch.binance.infra.lock

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceBatchAdvisoryLocks](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/lock/BinanceBatchAdvisoryLocks.kt) | class · public | Defines shared lock keys for daily and monthly recovery execution. |
| [PostgresSessionAdvisoryLockManager](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/infra/lock/PostgresSessionAdvisoryLockManager.kt) | class · public | Acquires/releases session advisory locks on a dedicated database connection. |

### batch.binance.ingestion

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceKlineIngestionRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/BinanceKlineIngestionRequest.kt) | record · public | Identifies one market/symbol/interval DAILY or MONTHLY source file. |
| [BinanceKlineIngestionResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/BinanceKlineIngestionResult.kt) | record · public | Returns source URL and parsed/affected row counts. |
| [BinanceKlineIngestionService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/BinanceKlineIngestionService.kt) | class · public | Coordinates download, parse, validation, persistence, row-count checks, file state, and post-commit cleanup. |

### batch.binance.ingestion.parsing

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceKlineZipParser](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/parsing/BinanceKlineZipParser.kt) | class · public | Reads ZIP CSV and resolves timestamp units into parsed candles. |
| [ParsedKlineCandle](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/parsing/ParsedKlineCandle.kt) | record · public | Carries parsed timestamps, OHLCV, trade counts, and other source candle fields. |

### batch.binance.ingestion.persistence

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceKlineCandleWriter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/persistence/BinanceKlineCandleWriter.kt) | class · public | Batch-upserts candles through JDBC and counts rows by source_file_id and the validated UTC period. |

### batch.binance.ingestion.validation

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceKlineCandleValidator](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/validation/BinanceKlineCandleValidator.kt) | class · public | Validates period/timestamps/duplicate conflicts, collapses exact duplicates, and records aligned forward gaps. |
| [BinanceKlineContinuityGap](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/validation/BinanceKlineContinuityGap.kt) | record · public | Describes a gap boundary and missing interval count. |
| [BinanceKlineValidationResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/ingestion/validation/BinanceKlineValidationResult.kt) | record · public | Returns validated candles, deduplication details, and continuity gaps. |

### batch.binance.partition.job

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [CandlePartitionJobConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/partition/job/CandlePartitionJobConfig.kt) | class · public | Registers the standalone partition-preparation Job. |
| [CandlePartitionStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/partition/job/CandlePartitionStepConfig.kt) | class · public | Parses the month range and records partition-preparation results. |

### batch.binance.partition

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [KlineCandlePartitionEnsureRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/partition/KlineCandlePartitionEnsureRequest.kt) | record · public | Parses the month range for partition preparation. |
| [KlineCandlePartitionEnsureResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/partition/KlineCandlePartitionEnsureResult.kt) | record · public | Returns the prepared month range and count. |
| [KlineCandlePartitionManager](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/partition/KlineCandlePartitionManager.kt) | class · public | Idempotently prepares KST monthly partitions, including periods touched by daily-derived candles. |

### batch.search.feature

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [ChartWindowFeatureGenerationRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/ChartWindowFeatureGenerationRequest.kt) | record · public | Parses and validates feature scope, windows, version, and UTC range. |
| [ChartWindowFeatureGenerationResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/ChartWindowFeatureGenerationResult.kt) | record · public | Returns symbol and generated/affected/skipped feature counts. |

### batch.search.feature.generation

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [ChartWindowFeatureCalculator](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureCalculator.kt) | class · package-private | Calculates vectors and shape, volatility, and volume summaries from candle windows. |
| [ChartWindowFeatureCandle](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureCandle.kt) | record · package-private | Carries input candle values required by feature calculations. |
| [ChartWindowFeatureGenerationService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureGenerationService.kt) | class · public | Builds continuous windows from complete candles and coordinates generation/storage by symbol and UTC month. |
| [ChartWindowFeaturePolicy](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeaturePolicy.kt) | class · public | Defines supported intervals/symbols/windows, stride, and destination tables. |
| [ChartWindowFeatureRow](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureRow.kt) | record · package-private | Carries window identity, vector, and summary metrics for storage. |
| [ChartWindowFeatureSymbol](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureSymbol.kt) | record · package-private | Carries feature-target symbol ID and market/symbol identity. |
| [ChartWindowFeatureTargetRange](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureTargetRange.kt) | record · package-private | Carries UTC boundaries used to select target windows. |
| [ChartWindowFeatureKey](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureKey.kt) | record · package-private | Start/end key used to check existing windows before expensive vector calculation. |
| [ChartWindowFeatureWriter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureWriter.kt) | class · package-private | Compares persisted window keys and transactionally replaces features in the target range. |
| [ChartWindowFeatureReplacement](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureReplacement.kt) | record · package-private | Holds a target range and its calculated replacement rows. |
| [ChartWindowFeatureSymbolWriter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureSymbolWriter.kt) | class · package-private | Saves all changed ranges for one symbol and UTC month in one transaction. |
| [ChartWindowFeatureWriteCoordinator](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureWriteCoordinator.kt) | class · package-private | Shares a JVM write limit across synchronous writes and all grouped sessions; acquires before transactions and releases after completion or failure. |
| [ChartWindowFeatureBulkWriter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureBulkWriter.kt) | class · package-private | Default daily transactional writer grouping multiple symbols into table-specific INSERT batches of up to 100 rows. |
| [ChartWindowFeatureBatchSession](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureBatchSession.kt) | class · public | Owns a bounded per-pipeline queue and writer pool; resolves each symbol result only after commit. |
| [ChartWindowFeatureWriteResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/generation/ChartWindowFeatureWriteResult.kt) | record · package-private | Carries affected rows and per-request queue/write nanoseconds. |

### batch.search.feature.job

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [ChartWindowFeatureJobConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/job/ChartWindowFeatureJobConfig.kt) | class · public | Registers the standalone fixed-window feature Job. |
| [ChartWindowFeatureStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/search/feature/job/ChartWindowFeatureStepConfig.kt) | class · public | Parses feature input and records service results as Step metrics. |

### batch.jdbc

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [JdbcBatchResults](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/jdbc/JdbcBatchResults.kt) | class · public | Counts successful single-row upserts including SUCCESS_NO_INFO from rewritten pgJDBC batches. |
