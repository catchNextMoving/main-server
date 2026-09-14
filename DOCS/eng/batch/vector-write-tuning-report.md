# Vector write tuning report

Measured 2026-09-14 · Branch `perf/daily-pipeline-throughput` · Existing local development PostgreSQL

This report covers the initial August 6–7 trials. Subsequent August 8–9 isolation runs restored the development
DB to 128MiB cache and 1GiB WAL capacity. See the [isolation report](vector-write-isolation-report.md) for the latest results and current state.

## Outcome

**Symbol-level commits were implemented and verified, but these additional trials did not improve total elapsed time.**
Four concurrent writers took 48.94% longer than eight, so the application default remains eight.

| Condition | UTC input day | Elapsed time | Change from August 5 |
| --- | --- | ---: | ---: |
| Previous optimization, 128MiB cache, per-range transactions, 8 writers | 2026-08-05 | 523.370 s | Reference |
| 8GiB cache, symbol transactions, 8 writers | 2026-08-06 | 646.827 s | +23.59% |
| 8GiB cache, symbol transactions, 4 writers | 2026-08-07 | 963.416 s | +84.08% |

Both new trials retained eight symbol workers, ten Hikari connections and JDBC INSERT rewriting enabled.
Only vector write concurrency was reduced to four in the second trial.

## Configuration during the initial additional trials

The PC had 31.38GiB of usable physical memory and approximately 20.83GiB available before tuning.
`shared_buffers` changed from 128MiB to 8GiB and `max_wal_size` from 1GiB to 4GiB.
`work_mem=4MiB` and `synchronous_commit=on` were retained. The `postgresql-x64-18` Windows service was restarted
once and the effective values plus `pending_restart=false` were verified. Two samples during the trials showed
10.31GiB and 10.84GiB available memory; these are samples, not continuous minimum/peak measurements.

8GiB is a reasonable experimental starting allocation for this 32GB PC, not a demonstrated performance optimum.
PostgreSQL also relies on OS caching, so increasing its own cache does not guarantee less physical I/O.
[PostgreSQL memory documentation](https://www.postgresql.org/docs/18/runtime-config-resource.html)

These settings were written to the development server's `postgresql.auto.conf`. To return to the original configuration
file values, run `ALTER SYSTEM RESET shared_buffers;` and `ALTER SYSTEM RESET max_wal_size;` as separate commands,
then restart the service. That rollback was performed in the subsequent isolation trial. No database was copied, restored or cleared.

For each symbol and UTC month, the generator checks keys and calculates changed windows before acquiring a write
permit. A separate Spring transactional bean writes all changed ranges and commits once. A failure rolls back all
earlier deletes and inserts in that symbol/month. Daily completion is recorded only after commit. Long historical
requests remain month-bounded, and matching stored keys still skip calculation and writes.

**The reduced count is commits, not SQL statements.** August 6 and 7 still made 11,745 and 11,864 range-write calls,
respectively, but each committed exactly 974 transactions. August 5 made 11,963 range calls with a transaction per range.
`BINANCE_FEATURE_WRITE_CONCURRENCY` limits writes per batch process, defaults to 8 and accepts 1..64.
Workers waiting for permits hold no DB connection. Four was used only for the second benchmark process.

Feature formulas, version, dimensions, target boundaries, stride and month ownership remain unchanged.
Both the original `embedding` and V2 `price_embedding` HNSW indexes were retained. All 172 HNSW indexes remained
valid and ready with an identical definition fingerprint before and after the trials.

## Five-run comparison

Elapsed and readiness rows are wall-clock seconds; other durations sum parallel worker calls.
For the first three runs, the range writer includes commit. For the final two, the symbol writer includes commit
and excludes permit waiting. Do not add nested or overlapping durations.

| Metric | Original Aug 3 | Optimized Aug 4 | Optimized Aug 5 | Symbol writes Aug 6 | Symbol writes Aug 7 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Elapsed seconds | 661.129 | 547.306 | 523.370 | 646.827 | 963.416 |
| Cache | 128MiB | 128MiB | 128MiB | 8GiB | 8GiB |
| Concurrent vector writers | 8 | 8 | 8 | 8 | 4 |
| Source candles | 304,862 | 304,862 | 304,862 | 304,862 | 304,862 |
| Aggregated rows | 169,813 | 169,802 | 169,787 | 169,813 | 169,802 |
| Generated vectors | 25,516 | 25,429 | 25,400 | 25,225 | 25,302 |
| Combined volume | 500,191 | 500,093 | 500,049 | 499,900 | 499,966 |
| Readiness seconds | 16.003 | 15.949 | 16.157 | 15.358 | 15.805 |
| Downloads seconds | 480.784 | 466.584 | 474.784 | 494.504 | 513.838 |
| CSV parsing seconds | 16.938 | 17.083 | 17.107 | 17.216 | 16.947 |
| Candle validation seconds | 0.044 | 0.051 | 0.044 | 0.045 | 0.049 |
| Candle writes seconds | 14.896 | 8.898 | 8.954 | 9.333 | 8.528 |
| Count verification seconds | 17.253 | 0.740 | 0.715 | 0.725 | 0.698 |
| Aggregation seconds | 44.824 | 38.789 | 39.203 | 39.737 | 36.537 |
| Existing vector keys seconds | 183.799 | 138.071 | 137.392 | 150.543 | 128.878 |
| Vector calculation seconds | 8.000 | 1.422 | 1.418 | 1.270 | 1.224 |
| Vector writes and commit seconds, excluding permit waits | 4313.570 | 3513.091 | 3319.071 | 4280.082 | 3778.465 |
| Range-write calls | 12,081 | 11,951 | 11,963 | 11,745 | 11,864 |
| Observed symbol commits | Not instrumented | Not instrumented | Not instrumented | 974 | 974 |
| Commit phase summed seconds | Not instrumented | Not instrumented | Not instrumented | 3.331 | 1.477 |
| Permit wait/entry summed seconds | N/A | N/A | N/A | 0.017 | 3037.265 |

Every run completed 974 symbols with 16 awaiting missing sources, 2,922 imported files, 48 missing files and zero
processing failures. Both new runs had equal generated/affected vector counts and zero skipped vectors, so they
were not replacing large numbers of existing vector rows. `WAITING_SOURCE` does not mean the ready symbols failed.

## Interpretation

- Transaction completion callbacks recorded exactly 974 commits and zero rollbacks per new run. Commit-phase
  duration is already included in symbol-write time.
- Four writers reduced summed DB write time from 4280.082 s to 3778.465 s but introduced 3037.265 s of summed permit
  waiting. Lower cumulative write duration with fewer simultaneous writers does not establish higher throughput.
- Actual elapsed time increased by 316.589 s, from 646.827 s to 963.416 s. These observations favor eight writers.
- Vector INSERT statements still showed `IO / DataFileRead`. Index-specific cost and physical versus cached reads
  were not separately measured; remaining work is dominated by range writes, particularly INSERT processing.
- Cache size, WAL capacity and transaction structure changed together. The first new run followed a restart, the
  second did not; input dates, cache and network conditions also differ. No individual change is established as
  the sole cause of the regression.

At the end of these initial trials, the requested 8GiB cache and symbol transactions remained in place, with concurrency default 8. They must not be
presented as an improvement over the earlier 523.370 s result or as production performance proof. Further diagnosis
should separate INSERT/DELETE and index-read costs and independently compare cache and transaction changes.
No additional input dates beyond the requested two were ingested.

## Validation and evidence

- 186 unit tests and two real JDBC integration tests passed.
- Session-local temporary tables verified a single commit across ranges, rollback of earlier deletes/inserts when
  a later range fails, idempotent retry cardinality, and reuse after failure. No test fixture rows were inserted in
  development business tables. Concurrency limits, failure release and interruption handling were also tested.
- Both committing daily benchmarks passed: August 6 run 411 and August 7 run 412.
- Recalculation of 840 actual August 7 vectors matched stored float32 vectors and every statistic.
- Fingerprint row totals matched generated vectors: 25,225 and 25,302. All measured source SHA-256 values still match
  the final source. The batch JAR built successfully at 53,323,440 bytes.
- This is not full API/search-server integration testing or production validation.

[Raw evidence](../../../weasel-batch/benchmark/results/2026-09-14/) includes settings, timings, results, DB state,
memory samples, source hashes and data fingerprints. Logs remain under `build/benchmark/cache8g-symboltx-w8-20260806/`
and `cache8g-symboltx-w4-20260807/`. Code and documentation remain uncommitted on the task branch; no deployment,
push or pull request was performed.
