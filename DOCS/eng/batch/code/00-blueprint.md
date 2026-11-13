# Batch Code Blueprint

This is a reading map for `weasel-batch/src/main/kotlin/wcwdfu/weasel/batch`. Commands and data policies belong to the [implementation/operations document](../binance-market-data-ingestion.md); API responses belong to the [common administration contract](../common-binance-batch-admin.md).

## Reading order

1. Use this page for entry points and ownership.
2. Follow [daily execution](01-daily.md) through automatic/manual paths and persisted state.
3. Read [recovery, importing, and audit](02-recovery-importing-audit.md) for distinct historical-data tasks.
4. Use [shared capabilities](03-shared-capabilities.md) for ingestion, aggregation, features, and infrastructure.

The class tables cover every top-level Java type in the batch source tree. Names link to source; kind and visibility reflect the implementation. Private nested types are documented by their containing source.

## Execution overview

```mermaid
flowchart TD
  Host["CLI / external launcher"] --> App["WeaselBatchApplication"]
  App --> Runner["launch: select Job / lock / exit"]
  Runner --> Daily["daily"]
  Runner --> Recovery["recovery"]
  Runner --> Importing["importing"]
  Runner --> Audit["audit"]
  Daily --> Ingest["ingestion"]
  Recovery --> Ingest
  Importing --> Ingest
  Daily --> Aggregate["aggregation"]
  Recovery --> Aggregate
  Daily --> Feature["search.feature"]
  Recovery --> Feature
  Runner --> Standalone["Standalone aggregation / features / partitions"]
  Standalone --> Aggregate
  Standalone --> Feature
  Ingest --> DB["weasel-core models / repositories / PostgreSQL"]
  Aggregate --> DB
  Feature --> DB
  Audit --> DB
```

This shows major execution calls, not every import or database access. Infrastructure provides HTTP, downloads, and locks; catalog provides symbol observation/persistence; partition prepares storage. APIs, entities, repositories, and migrations remain in their existing modules.

## Stable execution contracts

| CLI alias | Job | Step order |
| --- | --- | --- |
| discover-monthly | discoverMonthlyKlineJob | discoverMonthlyKlineStep |
| ingest-pending | ingestPendingKlineJob | ingestPendingKlineStep |
| ingest-one / ingest-single | ingestSingleKlineFileJob | ingestSingleKlineFileStep |
| discover-and-ingest | discoverAndIngestKlineJob | discoverMonthlyKlineStep → ingestPendingKlineStep |
| ensure-candle-partitions | ensureCandlePartitionsJob | ensureCandlePartitionsStep |
| aggregate-candles | aggregateKlineCandlesJob | aggregateKlineCandlesStep |
| generate-chart-window-features | generateChartWindowFeaturesJob | generateChartWindowFeaturesStep |
| run-daily-pipeline | runDailyMarketDataPipelineJob | prepareDailyMarketDataPipelineStep → coordinateDailyMarketDataPipelinesStep |
| run-manual-daily-pipeline | runManualDailyMarketDataPipelineJob | runManualDailyMarketDataPipelineStep |
| audit-historical-day | auditHistoricalBinanceDayJob | auditHistoricalBinanceDayStep |
| run-historical-month-recovery | runHistoricalMonthRecoveryJob | runHistoricalMonthRecoveryStep |

Names, ordering, JobParameters, and metric keys remain stable across package moves. A source-recheck interval determines when work is due; it does not schedule a new process.

## Where to change behavior

| Behavior | Start here |
| --- | --- |
| Command selection and exit status | binance.launch |
| Automatic target-day/backlog selection | binance.daily.coordination |
| Expected files and source readiness | binance.daily.preparation |
| Symbol stages, failures, and concurrency | binance.daily.execution |
| Monthly manifest / task resume | binance.recovery.manifest / execution |
| File discovery / queue claims | binance.importing.discovery / pending |
| CSV validation and candle persistence | binance.ingestion |
| Derived bucket boundaries and SQL | binance.aggregation.execution |
| Window policy, vectors, and feature storage | search.feature.generation |
| Manual request lifecycle | binance.manual and the owning job package |

## Dependency rules

- Daily, recovery, audit, and importing do not call each other's execution flows. They reuse ingestion, aggregation, catalog, partition, and feature capabilities.
- Requests/results belong to the owning capability; there is no shared DTO package.
- Job packages wire Spring Batch; coordination selects/sequences days; execution performs processing; preparation/manifest prepares targets. Lower-level processing does not depend on its caller's Job configuration.
- Daily follows job → coordination → execution → preparation; recovery follows job → execution → manifest. Earlier stages may directly use preparation services.
- Catalog observation and persistence remain separate. Daily preparation owns the transaction combining catalog changes, manifest creation, and target-day lifecycle events.
- Manual owns shared request state. Daily/monthly factories belong to their Jobs and convert persisted input within read-only transactions.
- Implementation types remain beside their owners. Cross-package records can be public; the tables show actual visibility.
- [BatchPackageBoundaryTest](../../../../weasel-batch/src/test/kotlin/wcwdfu/weasel/batch/BatchPackageBoundaryTest.kt) checks prohibited declared imports, not all runtime calls or reflection. [BatchInfrastructureConfigurationTest](../../../../weasel-batch/src/test/kotlin/wcwdfu/weasel/batch/BatchInfrastructureConfigurationTest.kt) checks the 11 Jobs and their Step wiring.

## Entry points and shared configuration

### batch.binance.config

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceJobProperties](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/config/BinanceJobProperties.kt) | class · public | Parses CLI and prefixed properties, CSV/enums, ALL, and TARGET. |

### batch.binance.launch

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceJobParameterFactory](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/launch/BinanceJobParameterFactory.kt) | class · public | Converts shared options into JobParameters and trigger metadata. |
| [BinanceKlineIngestionJobRunner](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/launch/BinanceKlineIngestionJobRunner.kt) | class · public | Selects a Job by CLI alias, applies daily/monthly locks, routes manual monthly requests, and returns an exit code. |

### batch.binance.manual

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [ManualBatchExecutionOutcome](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/manual/ManualBatchExecutionOutcome.kt) | class · public | Derives completion warnings from Step metrics and extracts execution errors. |
| [ManualBatchRequestService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/manual/ManualBatchRequestService.kt) | class · public | Loads persisted manual requests and updates waiting/running/completion states in separate transactions. |

### batch.binance.period

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinancePeriodFilter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/period/BinancePeriodFilter.kt) | record · public | Validates daily/monthly targets and ranges and resolves exclusive end boundaries. |

### batch.config

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BatchJsonConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/config/BatchJsonConfig.kt) | class · public | Registers the Jackson ObjectMapper used by batch components. |

### batch

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [WeaselBatchApplication](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/WeaselBatchApplication.kt) | class · public | Bootstraps the Spring context and JDBC Batch repository and returns the process exit code. |

## Maintenance

Update both language maps and source links when a class is added, moved, or removed. Job wiring changes require reviewing the contract table and context test together. Keep commands, API contracts, and database policies in their owning documents; this directory owns code relationships and responsibilities.
