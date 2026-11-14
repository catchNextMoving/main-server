# Recovery, Importing, and Audit Code Map

[Blueprint](00-blueprint.md) · [Shared capabilities](03-shared-capabilities.md) · [Operations](../binance-market-data-ingestion.md)

## Distinct use cases

| Purpose | Entry point | Scope |
| --- | --- | --- |
| Recover one completed historical month | HistoricalMonthRecoveryPipelineService | archive catalog → task manifest → import, aggregation, features |
| Discover files and consume a large queue | BinanceMonthlyDiscoveryService / BinancePendingIngestionService | listing → market_data_file → claim and source import |
| Inspect a historical day for missing symbols | HistoricalDayAuditService | archive availability compared with DB daily-candle presence |

Pending and single-file Jobs do not automatically generate derived candles or features. Run the standalone Jobs afterwards or use a coordinating daily/recovery pipeline. MonthlyDiscovery also supports daily period filters.

## Monthly recovery path

```mermaid
flowchart TD
  Job["Recovery Job / Step"] --> Manifest["ManifestService: historical catalog / monthly ZIPs"]
  Manifest --> Writer["ManifestWriter: symbols / files / tasks"]
  Writer --> Pipeline["PipelineService: task workers"]
  Pipeline --> Claim["StateService: token / lease / resume stage"]
  Claim --> Import["FileService + ingestion"]
  Import --> Aggregate["aggregation"]
  Aggregate --> Features["search.feature"]
  Features --> State["task completion / summary"]
```

The historical universe comes from Data Vision rather than only currently trading symbols. Recovery checks the three source ZIPs for the selected month. If no task exists and all three files are already imported, no new task is created. Existing tasks resume from saved stages. Source-incomplete and processing-failed results are distinct.

The Runner takes the monthly advisory lock. A manual request ID uses the monthly factory and lifecycle listener. A MONTHLY request passed through the original manual-daily command is routed to the monthly Job.

## Discovery and pending path

Discovery registers source listings in the queue. The claim service uses FOR UPDATE SKIP LOCKED, status/retry guards, and leases. Pending ingestion repeatedly delegates claimed files to shared ingestion. Prepare partitions before bulk workers. The discover-and-ingest Job runs discovery followed by pending ingestion.

## Audit limits

Audit compares archive availability with **1d candle presence** on the target day. It does not validate every 5m/1h row or feature window, and does not itself repair missing data.

## Class responsibilities

### batch.binance.audit.execution

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [HistoricalDayAuditService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/execution/HistoricalDayAuditService.kt) | class · public | Compares target-day archive availability with database daily-candle presence. |
| [HistoricalDayCandlePresenceReader](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/execution/HistoricalDayCandlePresenceReader.kt) | class · public | Queries market/symbol pairs with a 1d candle in the UTC day. |
| [HistoricalSymbolKey](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/execution/HistoricalSymbolKey.kt) | record · public | Identifies a market/symbol pair for audit comparison. |

### batch.binance.audit

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [HistoricalDayAuditMarketResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/HistoricalDayAuditMarketResult.kt) | record · public | Carries per-market catalog/source/database presence and missing symbols. |
| [HistoricalDayAuditRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/HistoricalDayAuditRequest.kt) | record · public | Validates the UTC audit day, markets, quote assets, and source-check settings. |
| [HistoricalDayAuditResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/HistoricalDayAuditResult.kt) | record · public | Collects market results and calculates catalog/presence/missing totals. |

### batch.binance.audit.job

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [HistoricalDayAuditJobConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/job/HistoricalDayAuditJobConfig.kt) | class · public | Registers the historical-day audit Job. |
| [HistoricalDayAuditStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/audit/job/HistoricalDayAuditStepConfig.kt) | class · public | Runs the audit service and records catalog/presence/missing metrics. |

### batch.binance.importing.discovery

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceMonthlyDiscoveryRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/discovery/BinanceMonthlyDiscoveryRequest.kt) | record · public | Parses discovery scope and daily or monthly period filters. |
| [BinanceMonthlyDiscoveryResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/discovery/BinanceMonthlyDiscoveryResult.kt) | record · public | Returns scanned, newly registered, and existing file counts. |
| [BinanceMonthlyDiscoveryService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/discovery/BinanceMonthlyDiscoveryService.kt) | class · public | Resolves symbols and source listings and registers undiscovered files. |

### batch.binance.importing.job

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinanceImportJobConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/job/BinanceImportJobConfig.kt) | class · public | Defines discovery, pending, single-ZIP, and discover-then-ingest Jobs. |
| [BinanceKlineDiscoveryStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/job/BinanceKlineDiscoveryStepConfig.kt) | class · public | Runs discovery and records scanned/new/existing file counts. |
| [BinanceKlineIngestionStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/job/BinanceKlineIngestionStepConfig.kt) | class · public | Defines pending and single-ZIP ingestion Steps. |

### batch.binance.importing.pending

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [BinancePendingFileClaimService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/pending/BinancePendingFileClaimService.kt) | class · public | Claims queue files using SKIP LOCKED, lease recovery, and retry guards. |
| [BinancePendingIngestionRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/pending/BinancePendingIngestionRequest.kt) | record · public | Validates status/period/market filters and limit/claim/retry settings. |
| [BinancePendingIngestionResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/pending/BinancePendingIngestionResult.kt) | record · public | Returns selected/imported/failed files and parsed/affected rows. |
| [BinancePendingIngestionService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/importing/pending/BinancePendingIngestionService.kt) | class · public | Repeatedly claims files up to the limit and invokes shared ingestion. |

### batch.binance.recovery.execution

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [HistoricalMonthRecoveryFileService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/execution/HistoricalMonthRecoveryFileService.kt) | class · public | Finds/claims monthly files for a task and summarizes import outcomes. |
| [HistoricalMonthRecoveryFileSummary](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/execution/HistoricalMonthRecoveryFileSummary.kt) | record · package-private | Carries recovery file counts/rows and all-imported status. |
| [HistoricalMonthRecoveryPipelineService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/execution/HistoricalMonthRecoveryPipelineService.kt) | class · public | Runs monthly tasks concurrently and resumes each symbol through import, aggregation, and features. |
| [HistoricalMonthRecoveryStateService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/execution/HistoricalMonthRecoveryStateService.kt) | class · public | Manages recovery task tokens/leases, stage outcomes, and result summaries. |
| [HistoricalMonthRecoveryTarget](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/execution/HistoricalMonthRecoveryTarget.kt) | record · package-private | Carries claimed task scope and resume-stage information. |

### batch.binance.recovery

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [HistoricalMonthRecoveryRequest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/HistoricalMonthRecoveryRequest.kt) | record · public | Validates a completed target month, scope, source checks, recovery, and feature settings. |
| [HistoricalMonthRecoveryResult](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/HistoricalMonthRecoveryResult.kt) | record · public | Returns monthly catalog/task/import/aggregation/feature counts. |

### batch.binance.recovery.job

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [HistoricalMonthRecoveryJobConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/job/HistoricalMonthRecoveryJobConfig.kt) | class · public | Wires the monthly recovery Job, Step, and manual-request listener. |
| [HistoricalMonthRecoveryStepConfig](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/job/HistoricalMonthRecoveryStepConfig.kt) | class · public | Calls recovery from CLI or stored manual input and records Step metrics. |
| [ManualMonthlyRecoveryExecutionListener](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/job/ManualMonthlyRecoveryExecutionListener.kt) | class · public | Updates manual monthly request running/completed/warning/failed state. |
| [ManualMonthlyRecoveryRequestFactory](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/job/ManualMonthlyRecoveryRequestFactory.kt) | class · public | Converts persisted MONTHLY requests into recovery input. |

### batch.binance.recovery.manifest

| Class/source | Kind/visibility | Responsibility |
| --- | --- | --- |
| [HistoricalMonthRecoveryManifest](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/manifest/HistoricalMonthRecoveryManifest.kt) | record · public | Carries catalog/source counts and task IDs to execute. |
| [HistoricalMonthRecoveryManifestService](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/manifest/HistoricalMonthRecoveryManifestService.kt) | class · public | Builds recovery scope from the Data Vision monthly symbol catalog and three source ZIP checks. |
| [HistoricalMonthRecoveryManifestWriter](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/manifest/HistoricalMonthRecoveryManifestWriter.kt) | class · public | Registers historical symbols/files and creates or refreshes symbol-month recovery tasks. |
| [HistoricalMonthRecoveryTaskRegistration](../../../../weasel-batch/src/main/kotlin/wcwdfu/weasel/batch/binance/recovery/manifest/HistoricalMonthRecoveryTaskRegistration.kt) | record · package-private | Returns task ID, creation flag, and source-incomplete flag. |
