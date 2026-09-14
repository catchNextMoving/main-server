# Binance Daily Batch Administrator API Contract

See the [daily code map](code/01-daily.md) for the batch classes implementing this contract.

## Conventions

The base path is `/api/v1/admin/batch/binance`. Every request uses the existing Google OAuth session and
revalidates that the current user row has `UserRole.ADMIN`. List pages are one-based and `size` is limited to 100.

- `targetDay`: UTC candle date being collected
- `executedOn`: Spring Batch execution date in `Asia/Seoul`, derived from `startedAt`
- `asOf`: instant at which the current symbol state was queried
- Automatic polling is not part of the contract. Fetch on page entry, filter or page changes, and explicit refresh.

A date run is long-lived accumulated state for `targetDay + scopeKey`. A batch execution is one actual
`runDailyMarketDataPipelineJob` invocation. They are different units.

This document describes daily-only detail endpoints. Use `common-binance-batch-admin.md` and `/job-executions` for the
top-level execution list and current executions across every Job. The daily endpoints and response fields remain
available for backlog targets and symbol-level details.

`POST /manual-requests` still creates daily requests. Monthly recovery uses
`POST /historical-recovery/manual-requests`; shared `GET /manual-requests` endpoints return both period types.
Daily responses include `targetMonth: null`; monthly responses have `targetDay: null` and `targetMonth: "yyyy-MM"`.
See the [monthly frontend contract (Korean)](../../ko/batch/monthly-recovery-frontend-integration_ko.md).

A manual request moves to `RUNNING` only after its audit execution has been created. Request outcomes include
`COMPLETED_WITH_WARNINGS`: at least one symbol completed, but waiting, stale, failed, or retry-exhausted work remains.
The linked daily run keeps its resumable current state. An execution with no completed symbol, or one that fails before
producing a pipeline result, is `FAILED`. Initialization failures and audit completion failures cannot prevent the
execution listener from finalizing the request from the Spring Batch result. This synchronization is event-driven and
does not use polling.

## Current Execution and History

- `GET /executions/current`
- `GET /executions?executedOn=2026-08-15&page=1&size=20`

The current endpoint returns the most recent visibility-TTL-valid `STARTING`, `STARTED`, or `STOPPING` execution as
`{"execution": ExecutionSummary}`. It returns `{"execution": null}` when none exists. A later execution marks any
remaining active audit row from a terminated process as `FAILED` at detection time.
Any target left in `PROCESSING_TARGET` for that execution is closed as `FAILED` with its detected completion time and
duration in the same transaction.
Internal `lastActivityAt` does not represent a periodic worker or a symbol-pipeline stage. It is an execution-audit
milestone timestamp refreshed when an execution or target starts or a target completes; each refresh extends
`visibleUntil` by two hours. This is only the TTL for treating a row as current in `/executions/current`; it is not work
ownership or a row lock. Normal 10–15 minute executions need no periodic renewal beyond those milestone updates. The
existing database column names `heartbeat_at` and `lease_until` remain unchanged for migration compatibility.

`executedOn` is optional. When present, it selects executions whose `startedAt` falls within that Seoul calendar day.

```json
{
  "items": [
    {
      "batchExecutionId": 1,
      "scopeKey": "BINANCE:ALL",
      "status": "STARTED",
      "currentStage": "PROCESSING_TARGET",
      "currentTargetDay": "2026-07-24",
      "plannedTargetCount": 4,
      "completedTargetCount": 1,
      "startedAt": "2026-08-15T01:00:00Z",
      "completedAt": null,
      "durationMs": null,
      "targets": [
        {
          "targetDay": "2026-07-23",
          "runId": 10,
          "status": "COMPLETED",
          "selectionReason": "REQUESTED",
          "startedAt": "2026-08-15T01:00:00Z",
          "completedAt": "2026-08-15T01:10:15Z",
          "durationMs": 615000
        }
      ]
    }
  ],
  "pagination": {"page": 1, "size": 20, "totalElements": 1, "totalPages": 1}
}
```

- `batchExecutionId` is the Spring Batch `JobExecution` ID.
- Execution `durationMs` is the whole Job duration.
- Target `durationMs` is the actual processing duration of one UTC target date.
- Target plans are persisted at execution start and are never reconstructed from the run table.
- A restarted preparation step reuses the first persisted target snapshot, including an empty plan.
- `REQUESTED` identifies the requested date and `BACKLOG` identifies a recovered older date.
- Execution stages are `PREPARING`, `PROCESSING_TARGET`, `COORDINATING`, and `FINALIZING`; they are not per-symbol stages.

## Date Runs and Symbol Details

- `GET /runs?targetDay=&status=&page=1&size=20`
- `GET /runs/{runId}`
- `GET /runs/{runId}/symbols?status=&statusGroup=&marketType=&query=&page=1&size=50`
- `GET /symbol-runs/{symbolRunId}`

Date runs return expected, ready, missing, check-error, imported, and failed file counts plus source-candle,
derived-candle, and feature row totals. Symbol details return stage timestamps, failure metadata, expected files,
and linked ingestion-file state.

`DailyRunSummary.targetDurationMs` projects `durationMs` from the most recent execution target that references the
run. If the same run was processed by multiple executions, recency is ordered by execution `startedAt`, execution ID,
and target ID. It is null when the newest target is still processing or no target record exists. A list query loads
the latest target durations for every run ID on the current page in one repository query rather than issuing per-run
queries.

`statusGroup=UNFINISHED` means `status <> COMPLETED`. The filter is applied in the database before total counts and
pagination. If both `status` and `statusGroup` are supplied, both conditions apply.

Execution timing is not duplicated in the date-run table. Execution and target snapshots are the sources of truth for
whole-Job and per-target durations. `DailyRunSummary` does not expose `targetStartedAt`, `targetCompletedAt`, or
`batchExecutionId`.
A date run does not own per-symbol pipeline timestamps, execution tokens, or leases. Use only the `timeline` from
`/symbol-runs/{symbolRunId}` for per-symbol stage timestamps.

## Current Symbol Lifecycle

- `GET /symbol-lifecycle/current/summary?assetClass=crypto&exchange=BINANCE`
- `GET /symbol-lifecycle/current?assetClass=crypto&exchange=BINANCE&category=ALL&page=1&size=50`

There is no `observedOn` parameter. Supported categories are `ALL`, `ACTIVE`, `NOT_TRADING`,
`UNSUPPORTED_CANDIDATE`, and `UNSUPPORTED_COMPLETED`; `NEW` is not a current-state category.

```json
{
  "asOf": "2026-08-17T01:00:00Z",
  "observationZone": "Asia/Seoul",
  "activeSymbolCount": 980,
  "notTradingSymbolCount": 12,
  "unsupportedCandidateCount": 8,
  "unsupportedCompletedCount": 1
}
```

List responses contain `asOf`, `observationZone`, `category`, `items`, and `pagination`. Every item has one concrete
`lifecycleCategory`:

- `ACTIVE`: currently `TRADING` with `missing_observation_count = 0`
- `NOT_TRADING`: currently `BREAK`, `HALT`, or `UNKNOWN` with `missing_observation_count = 0`
- `UNSUPPORTED_CANDIDATE`: not currently `DELISTED` and `missing_observation_count > 0`
- `UNSUPPORTED_COMPLETED`: currently `DELISTED`
- `ALL`: the disjoint union of those four current states

`ACTIVE` means currently tradable, not merely not delisted. Provider states such as `BREAK`, settlement-related
`HALT`, and pending or otherwise `UNKNOWN` states remain visible under `NOT_TRADING`.

## UTC Target-Day Symbol Events

- `GET /symbol-lifecycle/events/summary?targetDay=2026-08-16`
- `GET /symbol-lifecycle/events?targetDay=2026-08-16&eventType=ALL&page=1&size=20`
- `GET /symbol-lifecycle/events/summary`
- `GET /symbol-lifecycle/events?eventType=ALL&page=1&size=20`

Supported event types are `ALL`, `NEW`, and `UNSUPPORTED_COMPLETED`. The summary returns `targetDay`,
`newSymbolCount`, and `unsupportedCompletedCount`.

`targetDay` is optional. When present, it filters one UTC target date. When omitted, both endpoints query all UTC
target dates and the response-level `targetDay` is null. Every event item still returns its persisted `targetDay` and
`runId`. List ordering is newest first by `occurredAt` and event ID; event-type filtering and server-side pagination
apply in both modes.

Each item contains `eventId`, `eventType`, `targetDay`, `runId`, symbol identity and display fields, `occurredAt`, and
`reasonCode`. The event persists the causing run ID and target day directly; it never derives `targetDay` from the
calendar date of `occurredAt`. A composite foreign key guarantees that both values identify the same run.

- Explicit provider delist reason: `PROVIDER_STATUS_DELISTED`
- Confirmed missing-observation reason: `MISSING_FROM_EXCHANGE_INFO_CONFIRMED`

Daily coordination and standalone catalog synchronization fetch Binance `exchangeInfo` before opening a database
transaction. Catalog persistence, run acquisition, and lifecycle-event persistence then share one transaction, so HTTP
latency does not hold a database transaction and all three database changes commit or roll back together. Re-execution
does not duplicate the same run, symbol, and event type, and current-day catalog events are not attributed to backlog runs.
Catalog synchronization is internal to the `run-daily-pipeline` preparation step; standalone `sync-symbols` and
`check-daily-source` Jobs are not exposed. The preparation step uses a PostgreSQL session advisory lock, and a contender
fails with `ALREADY_RUNNING` before external HTTP or database writes. Candle ingestion, aggregation, and feature workers
do not use this lock.

## Frontend Rules

- Use only `/executions/current` for the current card and `/executions` for history.
- Display execution and target durations separately; do not add them together.
- Use `DailyRunSummary.targetDurationMs` for the date-run card; null means processing or no execution-target record.
- Display progress as `completedTargetCount / plannedTargetCount`.
- Use `selectionReason` to distinguish requested and backlog target dates.
- Current lifecycle has no date selector. Date-specific changes belong in the separate event section.
- Show `activeSymbolCount` as the tradable count and display `notTradingSymbolCount` separately.
- Accept `NOT_TRADING` in current-symbol filters and never present `BREAK`, `HALT`, or `UNKNOWN` as tradable.
- Use `statusGroup=UNFINISHED`; do not filter only the downloaded page in the browser.
- Render all error messages as plain text, never as HTML.

See [feature stage timing](feature-stage-monitoring.md) for preparation, queue, and storage durations on symbol detail timelines.
