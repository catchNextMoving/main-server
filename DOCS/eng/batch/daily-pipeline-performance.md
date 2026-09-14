# Daily pipeline performance measurement

See the [write options 1–3 report](vector-write-options-report.md) for the latest grouped INSERT, DELETE-skip and WAL-compression trials.

See the [isolation report](vector-write-isolation-report.md) for the latest independent comparisons and current settings.
The earlier combined cache, transaction and concurrency 8/4 trials are in the [vector write tuning report](vector-write-tuning-report.md).

## Scope and execution

`weasel-batch/benchmark/run.py` commits an unprocessed UTC day to the existing local development DB.
It never copies, deletes or restores databases. This is an opt-in `large` test requiring an explicit request
to ingest development data. It reads `DB_LOCAL_*` from the root `.env` and permits only loopback hosts.
Set `JAVA_HOME` to Java 21 and run from the project root:

```powershell
python weasel-batch/benchmark/run.py --day YYYY-MM-DD --label baseline --workers 8
python weasel-batch/benchmark/run.py --day YYYY-MM-DD --label optimized --workers 8 --rewrite-batched-inserts
python weasel-batch/benchmark/run.py --day YYYY-MM-DD --label symboltx-write4 --workers 8 --feature-write-concurrency 4 --rewrite-batched-inserts
```

Use another unprocessed day for the second command. Labels cannot overwrite previous evidence.
Settings, results, timings, progress snapshots, fingerprints and logs go to `build/benchmark/<label>`.
For a read-only check against vectors saved by the original implementation:

```powershell
python weasel-batch/benchmark/run.py --day YYYY-MM-DD --label verify-baseline --verify-baseline-only
```

The measured call is `DailyMarketDataPipelineService.run`: source readiness, download, parsing/validation,
candle writes, aggregation, feature calculation/writes, and progress records. Before symbol grouping, range-writer
timings include commits. After grouping, `ChartWindowFeatureSymbolWriter.replaceAll` includes commits while inner
`ChartWindowFeatureWriter.replaceAll` measures range deletes/writes participating in that transaction.
JVM/Spring startup, the scheduler, multi-day coordinator planning, preceding catalog synchronization and
post-run fingerprints are excluded. Timers exist only in the opt-in test; grouped writes have additional timers.

## Interpretation

`wallSeconds` is elapsed pipeline time. `inclusiveSeconds` includes nested measured calls;
`exclusiveSeconds` subtracts nested calls on the same thread. Parallel worker totals can exceed wall time.
Do not add parent and child timings. Volume is source candles + aggregated rows + generated features;
aggregation includes updates, so this is not necessarily the number of newly inserted DB rows.
Feature affected rows additionally include deleted rows. Source waiting/missing counts are separate from failures.

The coordinator's exclusive time covers permit waiting and entry/exit overhead. `FeatureTransaction.committed`
counts actual transaction-completion callbacks; its time covers beforeCommit through afterCompletion and is
already included in the symbol writer. Investigate any `FeatureTransaction.rolledBack` entries separately.

Adjacent days avoid rolling back development data but differ in values, symbol coverage, cache and network state.
Do not attribute the entire wall-time difference to code. Compare counts and normalized stage timings alongside
same-file SQL plans and identical-input correctness checks.

## Preserved behavior

Candle verification counts by file ID and the same validated UTC period. Feature range, continuity,
global stride and month-boundary ownership remain unchanged. Matching persisted keys skip calculation;
mismatched groups are calculated and all changes for one symbol/UTC month are replaced in one transaction.
Daily runs commit once per symbol with changes; long requests remain bounded to UTC months.
`BINANCE_FEATURE_WRITE_CONCURRENCY` (default 8, range 1..64) limits feature writes per process independently of
symbol workers. Permits are acquired after reads/calculation and before transactions, without holding a DB connection.
Volume summaries reuse the same formulas
and operation order. Feature version and dimensions do not change.

`BINANCE_JDBC_REWRITE_BATCHED_INSERTS` optionally enables pgJDBC multi-row INSERT rewriting (default `true`).
Successful single-row entries reported as `SUCCESS_NO_INFO` count as one with either driver setting.

## Development environment, 2026-09-13

Baseline: `develop` at `6d893c0`; PostgreSQL 18.3 on Windows; approximately 214 GiB; Flyway V39 already installed
while the source branch contains migrations through V38. The benchmark disables Flyway.
Workers: 8; Hikari connections: 10; shared buffers: 128 MiB; work memory: 4 MiB; synchronous commit: on.
No PostgreSQL configuration changes or restarts were performed.

A sampled daily feature partition has HNSW indexes on both `embedding` and V39's generated `price_embedding`.
Active feature INSERTs showed `IO / DataFileRead` waits. This is evidence for this development run, not proof
of the bottleneck in the separately reported 150-second environment.

Correctness evidence includes an exact baseline SHA-256 over 88 deterministic calculator inputs, exact vectors
and all statistics for 840 actual baseline features, and real PostgreSQL vector upsert/retry counts with JDBC
rewriting both enabled and disabled.

## Measured results

| Metric | Baseline: UTC 2026-08-03 | Optimized: UTC 2026-08-04 |
| --- | ---: | ---: |
| Elapsed pipeline time | 661.129 s | 547.306 s |
| Source candles | 304,862 | 304,862 |
| Aggregated rows | 169,813 | 169,802 |
| Generated features | 25,516 | 25,429 |
| Combined volume | 500,191 | 500,093 |
| Completed / waiting / failed symbols | 974 / 16 / 0 | 974 / 16 / 0 |
| Imported / missing files | 2,922 / 48 | 2,922 / 48 |
| JDBC INSERT rewriting | false | true |

Observed elapsed time decreased by 113.824 s (17.22%), with a 0.020% volume difference. This is an adjacent-day
comparison, not an identical-initial-state A/B experiment. In particular, do not attribute all observed feature-write
savings to the JDBC setting.

The following are **summed call seconds**. Readiness runs on the main thread; other rows sum parallel worker time.

| Stage | Baseline seconds | Optimized seconds |
| --- | ---: | ---: |
| Source readiness | 16.003 | 15.949 |
| ZIP download | 480.784 | 466.584 |
| CSV parsing | 16.938 | 17.083 |
| Candle validation | 0.044 | 0.051 |
| Candle DB writes | 14.896 | 8.898 |
| Persisted count verification | 17.253 | 0.740 |
| Derived candle aggregation | 44.824 | 38.789 |
| Existing feature keys | 183.799 | 138.071 |
| Vector calculation | 8.000 | 1.422 |
| Feature DB replacement/writes | 4313.570 | 3513.091 |

Calculator calls dropped from 306,856 to 25,429. Neither run skipped existing features, so this reduction comes
from excluding out-of-range historical windows before calculation. Aggregation code was unchanged, yet its time
also varied, demonstrating that execution conditions contribute to the differences.

### Identical-input checks

- Twelve source files were queried 48 times per variant, with equal counts. Median planning-plus-execution time
  on fresh connections was 88.064 ms vs 2.127 ms; a representative plan scanned 116 partitions vs one.
  JDBC prepared-plan reuse differs, so use the actual batch count-verification timings above for batch savings.
- An in-JVM calculator comparison used the same 88 inputs, six warmup rounds and twelve alternating measured rounds.
  Median time for 2,640 calculations was 200.130 ms vs 185.001 ms (7.56% lower), with exactly equal output rows.
  This lightweight comparison is not a production throughput prediction.

Final validation passed 182 unit tests, one real JDBC integration test, 840 stored-baseline feature comparisons
and the batch JAR build. This does not represent full API/external-service integration or production verification.

[Raw measurements](../../../weasel-batch/benchmark/results/2026-09-13/) are preserved. Ready symbols for UTC August 3
and 4 are now ingested in the development DB; sixteen symbols remain waiting for source files on each day.

### Additional next-day measurement: UTC 2026-08-05

On 2026-09-14, the same optimized code ingested the next unprocessed day once (run ID 410).
Preflight confirmed no source candles or daily run for that day and no other active queries.
The run retained eight workers, ten Hikari connections, JDBC INSERT rewriting enabled, and the PostgreSQL
settings above. No database copy, reset, or restart was performed.

| Metric | First optimized run: August 4 | Additional optimized run: August 5 |
| --- | ---: | ---: |
| Elapsed pipeline time | 547.306 s | 523.370 s (8 min 43 s) |
| Source candles | 304,862 | 304,862 |
| Aggregated rows | 169,802 | 169,787 |
| Generated / affected / skipped features | 25,429 / 25,429 / 0 | 25,400 / 25,400 / 0 |
| Combined volume | 500,093 | 500,049 |
| Completed / waiting / failed symbols | 974 / 16 / 0 | 974 / 16 / 0 |
| Imported / missing / failed files | 2,922 / 48 / 0 | 2,922 / 48 / 0 |
| Source readiness elapsed seconds | 15.949 | 16.157 |
| ZIP download summed seconds | 466.584 | 474.784 |
| CSV parsing summed seconds | 17.083 | 17.107 |
| Candle validation summed seconds | 0.051 | 0.044 |
| Candle DB writes summed seconds | 8.898 | 8.954 |
| Persisted count verification summed seconds | 0.740 | 0.715 |
| Derived aggregation summed seconds | 38.789 | 39.203 |
| Existing feature keys summed seconds | 138.071 | 137.392 |
| Vector calculation summed seconds | 1.422 | 1.418 |
| Feature DB replacement/writes summed seconds | 3513.091 | 3319.071 |
| Feature DB replacement/write calls | 11,951 | 11,963 |

Compared with the previous optimized run, elapsed time decreased by 23.935 s (4.37%) and summed feature-write
time by 5.52%. Compared with the August 3 baseline, these reductions were 20.84% and 23.06%, respectively.
Variation with identical optimized code further limits attributing the original 18.6% write reduction solely
to JDBC rewriting. This is another date with optimized code, not a rewriting on/off control experiment.
Feature INSERT statements again exhibited `IO / DataFileRead` during execution.
The final `WAITING_SOURCE` status reflects missing sources; all 974 ready symbols completed.

[Additional raw measurements](../../../weasel-batch/benchmark/results/2026-09-14/) and the logs/fingerprints in
`build/benchmark/optimized-repeat-20260805-live/` are preserved.
