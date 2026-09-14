# Daily vector generation and storage timing

The admin symbol detail endpoint `GET /api/v1/admin/batch/binance/symbol-runs/{symbolRunId}` adds these fields to `timeline`.
Existing fields and the `GENERATING_FEATURES` status code remain unchanged. Display the stage as `Vector generation and storage` / `벡터 생성·저장`.

| Field | Type | Meaning |
| --- | --- | --- |
| `featurePreparationDurationMs` | `number \| null` | Preparation (queries and calculation): symbol/candle/key reads, window selection, vector calculation, and write-request preparation; not CPU-only time. |
| `featureQueueDurationMs` | `number \| null` | Write wait: admission capacity, group collection, executor scheduling, and shared write-permit wait. |
| `featureWriteDurationMs` | `number \| null` | Storage and commit: from acquiring the shared permit through the transactional proxy return, including connection acquisition, DELETE, INSERT, index maintenance, and commit. |

Durations use monotonic `System.nanoTime()` and truncate sub-millisecond fractions.
They are persisted together with the successful symbol feature result in the completion-state transaction.
Historical, unfinished, and failed unmeasured records remain `null`; this does not expose partial failure durations or live queue depth.
Render missing/null values as `Not measured`, not zero. Measured zero is valid. Clients must tolerate absent fields when connecting to older backends.

Each symbol records its own wait and the **entire shared transaction duration**. Do not divide transaction time by the number of symbols.
Do not sum symbol write durations into total batch elapsed time: symbols in the same group share that interval.
For multiple write requests from one symbol, request wait/write durations are accumulated; a daily request lies within one UTC-month range.
Existing `featureStartedAt`/`featureCompletedAt`, execution `durationMs`, and `targetDurationMs` remain the stage/elapsed-time references.
Detailed durations exclude some outer completion-state work and are truncated, so their sum need not equal the existing stage duration exactly.

Grouped daily writes default to enabled. The synchronous per-symbol fallback (`BINANCE_FEATURE_GROUPED_INSERTS=false`) records the same breakdown.
Completion remains after commit; existing row counts and success/failure summaries retain their contracts.
The new fields are only on symbol detail timelines, not list/execution totals. Use the existing detail-fetch flow; new automatic polling is not required.

## Schema and validation scope

`V38_1__add_daily_feature_stage_durations.sql` adds three nullable bigint columns to `daily_market_data_symbol_run` and enforces nonnegative, all-null-or-all-measured values.
It does not copy or recalculate candles/vectors. Search V2 migration V39 is excluded; V1 deployment databases apply V38.1 after V38.
A development DB already at V39 needs out-of-order enabled **only for that local migration invocation**, not as a global deployment default.
This task did not modify business DB Flyway history. Apply V38.1 before using the new API/batch entity mapping.

Tests cover admission/shared-gate wait, shared write duration, completion persistence, measured/unknown API values, and old-row preservation and constraints using actual PostgreSQL session-local temporary tables.
The deployed UI and full daily performance were not retested. Lease renewal remains deferred by user decision; the expected one-minute production duration still needs observation.
