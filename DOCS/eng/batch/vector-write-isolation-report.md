# Isolating DB settings and vector transactions

Subsequent write-option trials are documented in the [latest report](vector-write-options-report.md).

Measured 2026-09-14 on the existing local development PostgreSQL. Branch: `perf/daily-pipeline-throughput`.

## Outcome

**Larger DB settings alone took 712.977 seconds; symbol transactions alone took 536.475 seconds.**
The two existing baseline observations were 547.306 and 523.370 seconds. The baseline was not rerun, as requested.

- Larger DB settings alone were 30.27% and 36.23% slower than those baselines. The development DB settings have been restored.
- Symbol transactions alone were 1.98% faster than the first baseline and 2.50% slower than the second. Their elapsed time was 0.21% above the baseline mean of 535.338 seconds; this sample does not establish a speed improvement.
- Compared with the earlier combined-change result of 646.827 seconds, restoring the DB settings reduced observed elapsed time by 17.06%. Different dates and cache conditions prevent identifying a sole cause.
- The reduction in commit count is verified and must be distinguished from an improvement in elapsed time.

## Conditions

| Condition | Larger DB settings only | Symbol transactions only |
| --- | --- | --- |
| UTC date / run ID | 2026-08-08 / 413 | 2026-08-09 / 414 |
| shared_buffers / max_wal_size | 8GiB / 4GiB | 128MiB / 1GiB |
| Transaction scope | Existing per-range | Per symbol and UTC month |
| Overall workers / maximum concurrent writers | 8 / 8 | 8 / 8 |
| Hikari / rewritten JDBC inserts | 10 / true | 10 / true |
| Actual vector commits | 11,977 | 974 |
| Elapsed seconds | 712.977 | 536.475 |

Both variants retained the earlier source-count range pruning, candidate filtering/calculation skipping, and JDBC insert rewriting.
The first variant restored the earlier per-range read/calculate/write order. The second collected replacements per symbol/month before writing them.
The transaction change therefore includes access ordering and transaction lifetime, not just an annotation change.

The first run did not restart PostgreSQL. Before the second, the shared_buffers and max_wal_size ALTER SYSTEM overrides
were reset separately and the Windows development service was restarted at 2026-09-14 02:37:36 KST.
128MiB / 1GiB and pending_restart=false were verified before execution. Cache and WAL settings were tested as one bundle;
their individual effects were not separated.

## Timings and volume

Overall and source-readiness durations are elapsed seconds; other stages are summed worker durations.
Vector writes include commit but exclude slot waiting. Commit-stage durations are already included in vector writes.
The original baseline runs did not separately instrument commits.

| Metric | Baseline 8/4 | Baseline 8/5 | Larger DB + symbol 8/6 | Larger DB only 8/8 | Symbol only 8/9 |
| --- | ---: | ---: | ---: | ---: | ---: |
| Overall elapsed seconds | 547.306 | 523.370 | 646.827 | 712.977 | 536.475 |
| Source candles | 304,862 | 304,862 | 304,862 | 304,862 | 304,862 |
| Derived candles | 169,802 | 169,787 | 169,813 | 169,787 | 169,813 |
| Generated vectors | 25,429 | 25,400 | 25,225 | 25,457 | 25,915 |
| Completed symbols | 974 | 974 | 974 | 974 | 974 |
| Failed symbols | 0 | 0 | 0 | 0 | 0 |
| Combined processed rows | 500,093 | 500,049 | 499,900 | 500,106 | 500,590 |
| Source readiness seconds | 15.949 | 16.157 | 15.358 | 15.334 | 15.528 |
| ZIP download seconds | 466.584 | 474.784 | 494.504 | 498.203 | 474.581 |
| CSV parsing seconds | 17.083 | 17.107 | 17.216 | 15.639 | 15.771 |
| Source validation seconds | 0.051 | 0.044 | 0.045 | 0.047 | 0.055 |
| Source DB writes seconds | 8.898 | 8.954 | 9.333 | 8.522 | 9.154 |
| Source count check seconds | 0.740 | 0.715 | 0.725 | 0.690 | 0.771 |
| Aggregation and writes seconds | 38.789 | 39.203 | 39.737 | 38.993 | 41.487 |
| Existing vector keys seconds | 138.071 | 137.392 | 150.543 | 150.137 | 144.731 |
| Vector calculation seconds | 1.422 | 1.418 | 1.270 | 1.445 | 1.505 |
| Vector writes and commits seconds | 3513.091 | 3319.071 | 4280.082 | 4809.015 | 3421.778 |
| Range write calls | 11,951 | 11,963 | 11,745 | 11,977 | 12,477 |
| Observed vector commits | Unmeasured | Unmeasured | 974 | 11977 | 974 |
| Commit stage seconds | Unmeasured | Unmeasured | 3.331 | 13.966 | 1.167 |
| Slot wait and entry seconds | N/A | N/A | 0.017 | N/A | 0.018 |

Each run processed 304,862 source candles and completed 974 ready symbols. The two new runs had zero failed/exhausted symbols,
2,922 imported files, 48 missing files and 16 waiting symbols. WAITING_SOURCE reflects missing sources, not ingestion failure.
Generated and affected vectors were equal: 25,457 on August 8 and 25,915 on August 9, with zero skipped vectors.
August 9 also performed 12,477 range writes, so the daily workloads were not identical.

## Interpretation and limits

- Per-range commits took 13.966 summed seconds; symbol commits took 1.167 seconds. Total vector writes in those runs took
  4809.015 and 3421.778 summed seconds respectively. Grouping transactions does not eliminate vector SQL or maintenance of both HNSW indexes.
- Symbol-mode slot waiting/entry overhead was only 0.018 summed seconds with concurrency 8.
- IO / DataFileRead was observed in both runs. Individual index cost and physical-disk versus OS-cache contributions were not isolated.
- Input dates, index contents, restart/cache state and network conditions differ. Two historical baselines and one run per condition
  do not establish statistical significance or a sole cause.
- Only the two requested unprocessed dates were ingested. No DB copy/reset, existing-data deletion or index removal was performed.

## Final state and validation

Development DB settings are **shared_buffers=128MiB, max_wal_size=1GiB**, with work_mem=4MiB and synchronous_commit=on.
The temporary per-range variant was removed and the original symbol implementation restored byte-for-byte; default concurrency is 8.
This is the final experimental state on the task branch, not a claim of proven performance improvement or a production deployment.

- Both committing benchmarks passed; fingerprint vector counts match generated counts.
- All 172 HNSW indexes remain valid/ready with definition hash `84386cf78043e82b83f3859537991ed4` unchanged.
- Recalculation verified 860 August 8 vectors and 960 August 9 vectors plus every statistic. bootJar succeeded with the existing artifact UP-TO-DATE; hashes are recorded in `isolation-validation.json`.
- The preceding [report](vector-write-tuning-report.md) records 186 unit and two real JDBC integration passes. Those unchanged implementation suites were not rerun here.
- The benchmark-only --transaction-scope argument chooses the commit observer; it does not change production transaction behavior.

[Raw evidence](../../../weasel-batch/benchmark/results/2026-09-14/) includes isolate-* results, settings, timings, fingerprints,
test XML and source hashes, plus isolation-comparison.json and isolation-range-generation.patch.
Logs remain in build/benchmark/isolate-cache8g-range-w8-20260808-live/ and isolate-cache128m-symbol-w8-20260809/.
An initial compile error stopped before DB access; the corrected run used the same unprocessed date and the failed log was preserved.
This report covers development DB experiments, not deployed performance validation.
