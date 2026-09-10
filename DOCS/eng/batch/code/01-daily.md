# Daily Execution Code Map

[Blueprint](00-blueprint.md) · [Shared capabilities](03-shared-capabilities.md) · [Administration contract](../daily-binance-batch-admin.md)

## Automatic path

```mermaid
flowchart TD
  Step["DailyBinancePipelineStepConfig"] --> Plan["CoordinatorPlanner: select days"]
  Step --> Catalog["CatalogSynchronizationService"]
  Step --> Coordinator["CoordinatorService: iterate planned days"]
  Coordinator --> Pipeline["PipelineService: process one day"]
  Pipeline --> Source["SourceReadinessService: manifest / availability"]
  Pipeline --> Executor["SymbolPipelineExecutor"]
  Executor --> Import["ingestion"]
  Import --> Aggregate["aggregation"]
  Aggregate --> Feature["search.feature"]
  Feature --> Summary["symbol completion / run summary"]
```

1. The automatic listener opens execution history.
2. Preparation plans the requested day plus due incomplete days in the same scope and persists target snapshots. An empty plan skips catalog synchronization.
3. Catalog persistence combines symbol changes, the reference-day manifest, and lifecycle events.
4. The coordinator processes planned days sequentially. Each pipeline obtains its manifest and checks ZIP/CHECKSUM availability.
5. Required partitions are prepared for processable symbols. Workers run ingestion → aggregation → features sequentially within a symbol, in parallel across symbols. Completed stages are skipped on resume.
6. Symbol results update the run summary, target snapshots, and execution history.

## Manual path

ManualDailyBatchRequestFactory uses the stored day, markets, and symbols. The manual Step directly supplies that one target day to the coordinator, bypassing automatic backlog planning and the catalog-preparation Step. Source checks and symbol processing remain shared.

An automatic `run-daily-pipeline --target-day=...` invocation can still process older incomplete runs. It is not a one-day-only manual request.

## State ownership

| Unit | Owner | Storage |
| --- | --- | --- |
| Execution and selected-day snapshots | DailyBatchExecutionAuditService | daily_market_data_batch_execution / target |
| Day/scope summary | DailyMarketDataRunStateService | daily_market_data_run |
| Symbol stage, token, and lease | DailyMarketDataSymbolRunStateService | daily_market_data_symbol_run |
| Source availability | DailyKlineSourceCheckWriter | expected files and symbol/run summaries |
| Actual import | DailyMarketDataFileService + ingestion | market_data_file |

The pipeline suspends an enclosing transaction and uses state/file/persistence service boundaries instead of one transaction for download through feature generation. One symbol failure does not stop other symbols. Job COMPLETED or exit code zero does not prove that every source is present or every symbol completed.

## Class responsibilities

### batch.binance.daily.coordination

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [DailyBatchExecutionAuditService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/coordination/DailyBatchExecutionAuditService.java) | class · public | Persists execution and target snapshots, start/completion times, and durations. |
| [DailyMarketDataCoordinatorPlanner](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/coordination/DailyMarketDataCoordinatorPlanner.java) | class · public | Selects the requested day and due incomplete runs within the same scope and execution limit. |
| [DailyMarketDataCoordinatorService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/coordination/DailyMarketDataCoordinatorService.java) | class · public | Processes planned days sequentially, updating target history and aggregate results. |

### batch.binance.daily

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [DailyMarketDataCoordinatorRequest](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/DailyMarketDataCoordinatorRequest.java) | record · public | Combines pipeline input with the per-execution target-day limit. |
| [DailyMarketDataCoordinatorResult](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/DailyMarketDataCoordinatorResult.java) | record · public | Summarizes multiple target days as Step metrics. |
| [DailyMarketDataPipelineRequest](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/DailyMarketDataPipelineRequest.java) | record · public | Combines source/ingestion/aggregation/feature settings and derives per-day/symbol requests. |
| [DailyMarketDataPipelineResult](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/DailyMarketDataPipelineResult.java) | record · public | Returns run status and symbol/file/candle/feature counts. |

### batch.binance.daily.execution

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [DailyMarketDataFileService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailyMarketDataFileService.java) | class · public | Links expected files to ingestion records, claims files, and summarizes import results. |
| [DailyMarketDataPipelineService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailyMarketDataPipelineService.java) | class · public | Runs ingestion → aggregation → features for ready symbols, coordinating resume and failure isolation. |
| [DailyMarketDataRunStateService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailyMarketDataRunStateService.java) | class · public | Aggregates symbol results into run status and output. |
| [DailyMarketDataSymbolRunStateService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailyMarketDataSymbolRunStateService.java) | class · public | Claims symbol tokens/leases and persists stage completion or failure. |
| [DailyPipelineFiles](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailyPipelineFiles.java) | record · package-private | Carries the market_data_file IDs associated with a symbol task. |
| [DailyPipelineFileSummary](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailyPipelineFileSummary.java) | record · package-private | Summarizes file outcomes/rows and determines whether all expected files were imported. |
| [DailySymbolPipelineExecutor](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailySymbolPipelineExecutor.java) | class · public | Runs symbol tasks through a reusable bounded worker pool and closes it on shutdown. |
| [DailySymbolPipelineTarget](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/execution/DailySymbolPipelineTarget.java) | record · package-private | Carries the symbol run and market/symbol identity for a worker. |

### batch.binance.daily.job

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [DailyBatchExecutionListener](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/job/DailyBatchExecutionListener.java) | class · public | Records automatic daily Job start/completion in execution history. |
| [DailyBinancePipelineStepConfig](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/job/DailyBinancePipelineStepConfig.java) | class · public | Defines automatic planning/catalog preparation and target-day coordination Steps. |
| [DailyMarketDataJobConfig](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/job/DailyMarketDataJobConfig.java) | class · public | Wires Steps and listeners for automatic and manual daily Jobs. |
| [ManualDailyBatchExecutionListener](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/job/ManualDailyBatchExecutionListener.java) | class · public | Synchronizes manual daily execution history and request status with the Job outcome. |
| [ManualDailyBatchRequestFactory](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/job/ManualDailyBatchRequestFactory.java) | class · public | Validates DAILY requests and converts persisted scope into a single-day coordinator request. |
| [ManualDailyBinancePipelineStepConfig](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/job/ManualDailyBinancePipelineStepConfig.java) | class · public | Executes the stored manual target day, records metrics, and fails when no work completed. |

### batch.binance.daily.preparation

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [DailyKlineSourceCheckRequest](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailyKlineSourceCheckRequest.java) | record · public | Defines target day, market/symbol/interval scope, recheck policy, and scope key. |
| [DailyKlineSourceCheckResult](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailyKlineSourceCheckResult.java) | record · public | Carries readiness, available/missing/check-error counts, and check metadata. |
| [DailyKlineSourceCheckWriter](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailyKlineSourceCheckWriter.java) | class · public | Persists availability, absence, check errors, and next-check times and updates readiness summaries. |
| [DailyKlineSourceManifestService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailyKlineSourceManifestService.java) | class · public | Freezes expected symbols/files for a day and scope and reuses an existing manifest. |
| [DailyKlineSourceReadinessService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailyKlineSourceReadinessService.java) | class · public | Checks due ZIP/CHECKSUM availability concurrently and coordinates persistence. |
| [DailySymbolCatalogPersistenceService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailySymbolCatalogPersistenceService.java) | class · public | Combines catalog updates, run manifest creation, and target-day lifecycle events in one transaction. |
| [DailySymbolCatalogSynchronizationService](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailySymbolCatalogSynchronizationService.java) | class · public | Observes the exchange catalog and delegates daily persistence. |
| [DailySymbolLifecycleEventRecorder](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailySymbolLifecycleEventRecorder.java) | class · public | Persists catalog lifecycle candidates as target-day run events. |
| [DailySymbolSelectionMode](../../../../weasel-batch/src/main/java/wcwdfu/weasel/batch/binance/daily/preparation/DailySymbolSelectionMode.java) | enum · public | Distinguishes automatic eligibility, manual explicit symbols, and manual all-symbol selection. |
