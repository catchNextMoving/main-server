# Common Binance Batch Administrator API Contract

See the [code blueprint](code/00-blueprint.md) for Job/Step wiring and batch class ownership.

## Scope

The base path is `/api/v1/admin/batch/binance`. The common API reads Spring Batch metadata, so every registered Job
and future unknown Jobs are visible through the same execution model. Flyway owns the Spring Batch metadata tables;
runtime schema initialization is disabled and the API and batch servers must use the same database.
The batch application explicitly enables the JDBC JobRepository instead of the Spring Boot 4 / Spring Batch 6
resourceless default.

Administrators can start monthly recovery with `POST /historical-recovery/manual-requests`.
See the [monthly recovery integration contract (Korean)](../../ko/batch/monthly-recovery-frontend-integration_ko.md)
for request fields, lifecycle states, and frontend handoff. The existing ID-only host launcher dispatches `MONTHLY`
requests to `runHistoricalMonthRecoveryJob`; API and batch images must both be updated.

- `GET /job-executions?executedOn=&jobName=&status=&page=1&size=20`
- `GET /job-executions/current`
- `GET /job-executions/{executionId}`

`executedOn` is interpreted in `Asia/Seoul`. The current endpoint returns every `STARTING`, `STARTED`, and `STOPPING`
execution in descending order, allowing independently locked Jobs to be shown at the same time.

Each summary includes the Spring Batch `executionId`, `jobName`, stable `jobType` and `category`, `triggerType`, raw
`status`, `effectiveStatus`, `metricsAvailable`, `metricsErrorCode`, timestamps, step progress, aggregate
read/write/filter/skip counts, aggregate public `metrics`, exit information, and an allowlisted parameter map. Unknown future Jobs use `OTHER`
while retaining their raw name and execution state.

When no explicit exit message exists, `exitMessage` is `성공하였습니다.` for completion without warnings and
`실행은 종료되었으나 실패하거나 미완료된 작업이 있습니다.` for `effectiveStatus=COMPLETED_WITH_WARNINGS`.
Each step applies the same rule using its own warning metrics. Raw Spring Batch `status` and `exitCode` are preserved.
For a failed execution, the message contains at
most 300 characters from the deepest cause or first error line, without package names or stack frames. The raw stack
trace remains in Spring Batch metadata and server logs and is not returned by the administrator API. Step exit
messages use the same rule.

`readCount`, `writeCount`, `filterCount`, and `skipCount` are chunk metrics for items returned by an `ItemReader`,
passed to an `ItemWriter`, removed by an `ItemProcessor`, or skipped by a configured skip policy. Tasklet steps such as
the daily coordinator do not use those chunk components, so zero is expected and must not be interpreted as candle or
feature throughput. Use the execution-level `metrics`, `steps[].metrics`, and `dailyExecution` instead.

`effectiveStatus` is `COMPLETED_WITH_WARNINGS` when the Job completed but an allowlisted step metric reports waiting,
stale, failed, retry-exhausted, pending, failed-file, failed-task, or source-incomplete work. This preserves the raw
Spring Batch status while preventing isolated incomplete work from being hidden.

The detail response contains step timings, built-in counts, exit results, and allowlisted execution-context metrics.
Each step also contains `metricsAvailable` and `metricsErrorCode`. When a context cannot be decoded,
`metricsErrorCode` is `EXECUTION_CONTEXT_UNREADABLE`; the execution and raw Spring Batch status remain visible while
that step's metrics are returned as an empty object. Raw serialized contexts and non-allowlisted parameters are never
returned.

Automatic and manual daily coordinator steps record run and symbol outcomes, expected/imported/failed files, source
candle rows, derived rows, and feature throughput. The list-level `metrics` field sums those public metrics for the
execution, while `dailyExecution` is the current snapshot of the linked daily execution and its targets.

The batch writer and API reader share job names, descriptors, public parameters and metrics, and warning metrics through
`BinanceBatchObservationContract` in `weasel-core`.

Spring Batch metadata timestamps do not carry a timezone and are stored and interpreted as UTC. The batch JVM must
write metadata in UTC. The API explicitly converts these values to UTC `Instant`s regardless of its JVM default
timezone, and the frontend handles Korean time display. Hosts and containers do not need to switch to KST.
The start of `executedOn` and the following day in `Asia/Seoul` are converted to UTC for an inclusive-start,
exclusive-end query. For example, `2026-09-05` covers `2026-09-04 15:00 UTC` through, but excluding,
`2026-09-05 15:00 UTC`. Candle ranges and timestamps remain UTC.

## Domain Details

- `dailyExecution` contains the existing daily execution target snapshot for automatic and manual daily Jobs.
- `historicalRecovery` contains the current `historical_month_recovery_task` aggregate for the target month.

`historicalRecovery.scope` is `CURRENT_TARGET_MONTH_STATE`; it is resumable current state, not an immutable snapshot of
the selected execution. Use `steps[].metrics` for counts recorded by that execution and `historicalRecovery` for the
latest recovery state.

Use `GET /historical-recovery/tasks?targetMonth=2018-02&status=FAILED&marketType=SPOT&query=BCC&page=1&size=50`
and `GET /historical-recovery/tasks/{taskId}` to inspect current per-symbol recovery counts, stage timestamps, attempts,
failure stage, and error message. Filters are applied before database pagination.

The existing daily `/executions`, `/executions/current`, `/runs`, and `/symbol-runs` endpoints are unchanged. Use the
common endpoints for the top-level all-Job view, then use the daily endpoints for backlog-day and symbol details.
