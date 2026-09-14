# Vector write code review

Reviewed: 2026-09-14 · Branch: `perf/daily-pipeline-throughput` · Base commit: `6d893c0`

## Outcome and scope

Reviewed the batch performance changes and hardened shared write concurrency, asynchronous failure handling, and queue shutdown.
This review does not change vector formulas, window selection policy, index definitions, or search request contracts.
No further large structural refactor was identified. Post-deployment observation remains separate.

## Search V2 separation

- This branch does not contain `V39__add_fixed_window_price_embedding.sql`. That change belongs to commit `4f4a5b2` on `feat/search-pipeline-v2`.
- The performance changes do not add V2 migrations or alter search APIs. Admin timing adds V38.1 and nullable admin timeline fields separately. Batch INSERTs write the existing `embedding` without referencing `price_embedding`.
- The development DB has a successful V39 record and 172 valid, ready HNSW indexes. PostgreSQL maintains its generated price column and price index during writes; earlier measurements include that cost.
- A deployment DB without V39 does not perform price projection or price-index maintenance. Its actual migration history was not inspected during this review.
- Search version activation and database migration are separate: a V1 search runtime still incurs the additional write work if V39 exists in its DB.
- Fixed-window tables such as `chart_window_feature_fixed_24` are separate by window size and partitioned by `interval_code`. Grouping uses window size and interval.

## Review fixes

| Area | Finding | Resolution |
| --- | --- | --- |
| Write concurrency | Grouped sessions bypassed the existing shared semaphore and could exceed the configured limit during overlapping runs. | Synchronous writes and all grouped sessions share one JVM-level gate, acquired before the transaction and released after commit or rollback. |
| Completion state failures | A `completeFeatures` failure after an asynchronous commit could bypass symbol failure handling and prevent summarization. | Both paths use the same failure recording and logging. Failure-recording errors still propagate. |
| Queue lifecycle and validation | Empty submissions succeeded after close; invalid lists could leak capacity; another close caller could return before writes finished. | Validate and snapshot before admission, reject even empty submissions after close, and make every close caller await accepted writes. |
| Generation coupling | Synchronous/deferred selection passed a nullable session together with a nullable results list. | Supply the write operation to the shared generation loop; deferred entry requires a session. |

The 128-request group and 100-row INSERT limits are retained. Writer threads have numbered names.
Group atomicity, whole-group rollback, and post-commit symbol completion remain intact.

## Validation

- **195 small tests and 2 real PostgreSQL integration tests**, with no failures, errors, or skips.
- New coverage: shared concurrency across two grouped sessions and synchronous writes, completion-state failure, invalid-submission capacity retention, and concurrent close callers waiting for writes.
- Existing compatibility check for vectors and statistics across 88 deterministic inputs passed.
- DB tests use session-local temporary tables only. Tables without a V2 price column cover INSERT, retry, grouped rollback, and 201-row batching. This is not a fresh full V1-schema migration test.
- `bootJar` and `git diff --check` passed. The embedded core JAR contains no V39 migration.
- No DB copy, reset, business-data deletion, or additional daily ingestion occurred.

The earlier **313.484 seconds** belongs to the pre-review grouped implementation. No full daily timing run or ANN recall/ranking validation was repeated after these fixes.
Final review evidence is separate from the measured source hashes; historical evidence is preserved.

## Deployment settings and remaining operational checks

Grouped writes default to `true` in the application; deployment does not require an extra activation setting. These are the code defaults, which environment variables can override:

```dotenv
BINANCE_JDBC_REWRITE_BATCHED_INSERTS=true
BINANCE_FEATURE_GROUPED_INSERTS=true
BINANCE_FEATURE_WRITE_CONCURRENCY=8
BINANCE_FEATURE_SKIP_EMPTY_DELETES=false
```

Explicitly setting `BINANCE_FEATURE_GROUPED_INSERTS=false` restores synchronous per-symbol writes.

Eight ingestion/calculation workers require the separate `daily-symbol-worker-count=8` setting.
Deployment environment settings were not modified. Development DB settings remain `shared_buffers=128MB`, `max_wal_size=1GB`, and `wal_compression=off`.
The unhelpful skip-empty-DELETE experiment remains disabled; combining it with grouped writes was not tested.

The shared gate is per JVM, not a cross-JVM concurrency limit. A failed group may involve up to 128 symbol requests.
Long queue/write delays exceeding the existing pipeline lease and overlapping same-range writes from multiple JVMs are outside this validation.
After deployment, check effective settings, completion/failure counts and timing, and connection waits.

See [write-option results](vector-write-options-report.md) for historical timings and exact accuracy-validation scope.

## Admin batch monitoring compatibility

Job/Step names, observation keys, and existing admin fields remain unchanged. Detailed timing adds nullable DB columns and symbol timeline fields.
`AdminBatchQueryService` and `AdminDailyRunResponseAssembler` read existing symbol states, counts, and timestamps.
Symbol completion is recorded after a group commits; daily totals are summarized after all accepted writes and completion callbacks finish.
Live symbol states update in succession after group commits. Daily totals are not refreshed on every INSERT.
The interval from `featureStartedAt` to `featureCompletedAt` includes calculation, group collection/queue wait, writes, commit, and completion-state recording.
Summed per-symbol stage time differs from overall wall time under parallel execution.
`totalProcessedRowCount` adds source, derived, and generated/already-matching vectors, not DELETE or repeated INSERT operations.
Admin query and HTTP contract tests were rerun successfully. The deployed UI and live Grafana collection were not checked.
Dedicated queue-length and active-writer metrics are not part of this work.

See [detailed timing](feature-stage-monitoring.md) for the subsequent timing extension, migration, frontend contract, and user-deferred lease renewal.
