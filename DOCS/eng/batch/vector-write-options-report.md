# Vector write options 1–3

Measured 2026-09-14 on existing local development PostgreSQL. Branch: `perf/daily-pipeline-throughput`.

## Outcome

**Only option 1 showed a substantial elapsed-time reduction in these observations.** No HNSW quality parameters,
index removal, vector dimension reduction or quantization were used.

| Condition | UTC input date | Elapsed | Versus latest reference |
| --- | --- | ---: | ---: |
| Prior reference: original DB settings, symbol transactions | 2026-08-09 | 536.475 s | Reference |
| 1: grouped INSERTs with asynchronous persistence | 2026-08-10 | **313.484 s** | **−41.57%** |
| 2: skip DELETE for empty ranges only | 2026-08-11 | 681.467 s | +27.03% |
| 3: connection-local lossless WAL compression only | 2026-08-12 | 667.302 s | +24.39% |

Option 1 was also roughly 40–43% shorter than the earlier 547.306/523.370 s observations. Each option ran once on
a different unprocessed date; these are observations, not attribution of the entire difference to one mechanism.
No additional baseline or combined fourth experiment was run.

## Implementations

Option 1 collects up to 128 daily symbol requests and groups rows by table/interval into INSERT batches of up to
100 rows. It made 423 JDBC INSERT batch calls, averaging 59.67 rows, versus roughly 12,000 calls averaging 2.1 rows in
the other runs. Eight group transactions committed. It changes SQL batch size, access order and execution topology
as well as commit scope, so the reduction is for the whole grouped-write path.

Eight ingestion/calculation workers run alongside a separate pool of up to eight persistence workers; Hikari
remains capped at ten connections. The request queue is bounded to writer count × 128 × 2. Results complete only
after actual commits; partial tails are flushed before summary. A group failure rolls back all its changes and
marks its symbols failed for retry. This enlarges the retry unit. Connection sharing increased some summed source,
aggregation and key-read durations even though total elapsed time decreased.

Option 2 reuses the existing-key lookup to skip DELETE for empty ranges; populated ranges retain replacement
semantics. It issued zero DELETEs. The trial had no other writers and does not validate every competing-writer
scenario. It remains disabled by default because no speed benefit was demonstrated.

Option 3 uses JDBC startup options `-c wal_compression=pglz` only on benchmark connections. It does not change
global settings or restart PostgreSQL. This is lossless compression of WAL page images, with possible added CPU
cost. [PostgreSQL WAL settings](https://www.postgresql.org/docs/18/runtime-config-wal.html)
Observed server WAL increased by 4343.06 MiB, versus 6501.12 MiB in uncompressed option 2, approximately 33.20% less.
Different dates and server-wide source/derived/vector/background activity limit this comparison; it is not vector-only WAL.

## Timings and counts

Overall and source-readiness values are elapsed seconds; other stages are summed worker durations. DELETE and
INSERT are timed at JDBC execution, commits through transaction-completion callbacks.
INSERT counts are JdbcTemplate.batchUpdate calls, not directly observed server statement counts after driver rewriting. Full-row verification and
fingerprints run after the elapsed timer; capturing expected rows is included in elapsed time.

| Metric | option1-grouped | option2-skipdelete | option3-walpglz |
| --- | ---: | ---: | ---: |
| Elapsed seconds | 313.484 | 681.467 | 667.302 |
| Change versus 536.475 s | -41.57% | +27.03% | +24.39% |
| Source candles | 304,862 | 304,980 | 305,175 |
| Derived candles | 169,802 | 169,852 | 169,987 |
| Generated vectors | 25,240 | 25,298 | 25,354 |
| Completed symbols | 974 | 975 | 975 |
| Waiting symbols | 16 | 16 | 16 |
| Failed symbols | 0 | 0 | 0 |
| Source readiness seconds | 16.672 | 16.782 | 16.747 |
| Download seconds | 424.906 | 487.268 | 491.847 |
| Parsing seconds | 18.155 | 17.515 | 18.214 |
| Source writes seconds | 16.540 | 10.022 | 10.673 |
| Source count check seconds | 6.314 | 0.962 | 0.987 |
| Aggregation seconds | 95.239 | 46.364 | 48.098 |
| Existing vector keys seconds | 281.035 | 152.460 | 158.135 |
| Vector calculation seconds | 1.881 | 1.778 | 1.820 |
| Vector DELETE seconds | 55.751 | 0.000 | 45.913 |
| Vector INSERT seconds | 1711.012 | 4527.942 | 4354.529 |
| Commit stage seconds | 0.024 | 1.337 | 1.157 |
| JDBC INSERT batch calls | 423 | 11860 | 11868 |
| Mean rows per JDBC INSERT batch | 59.67 | 2.13 | 2.14 |
| Vector DELETE calls | 11760 | 0 | 11868 |
| Actual vector commits | 8 | 974 | 975 |
| Observed server WAL MiB | 5897.36 | 6501.12 | 4343.06 |
| Verified persisted vectors | 25240 | 25298 | 25354 |

A new symbol appears from August 11. Each run had zero failed/exhausted symbols, 48 missing files and 16 waiting
symbols. WAITING_SOURCE reflects missing archives, not failure of ready symbols. August 11 completed 975 symbols
but committed vectors 974 times because a symbol without eligible windows needs no write transaction.

## Search invariants and validation limits

- Calculator and policy SHA-256 values are unchanged. Formulas, dimensions, version, stride and target-range policies remain intact.
- All **75,892** submitted vectors were compared with persisted rows, including float32 vectors, every numeric
  statistic, symbol/market/time/version metadata, missing rows and unexpected rows. Fingerprint counts also match.
  This validates stored data; it is not a full search-engine recall/ranking regression and does not promise identical ANN results.
- Both HNSW index families remain: 172 valid/ready indexes, definition hash `84386cf78043e82b83f3859537991ed4` unchanged.
- 191 unit tests and two real JDBC integration tests passed. Tests cover 201 rows in three JDBC INSERT batches capped at 100 rows,
  group rollback, duplicate rejection, post-commit completion, failed-group state, partial tails and conditional DELETE behavior.
- The batch JAR built successfully at 53,337,055 bytes. Measured source hashes are preserved separately from subsequent review fixes and default changes.

## Final state and evidence

Development settings remain 128MiB shared_buffers, 1GiB max_wal_size, global wal_compression=off and
synchronous_commit=on. Both flags defaulted to false during these experiments. Final code defaults to BINANCE_FEATURE_GROUPED_INSERTS=true and BINANCE_FEATURE_SKIP_EMPTY_DELETES=false; see the [code review and current settings](vector-write-code-review.md).
Options were enabled per benchmark process, not deployed or activated as production defaults. Option 1 is the
performance candidate; search regression acceptance for permanent activation remains separate.
No DB copy/reset or index removal occurred; only the requested August 10–12 dates were added.

[Evidence](../../../weasel-batch/benchmark/results/2026-09-14/) includes option1/2/3 files, options123-comparison.json,
options123-validation.json, source hashes and DB states. Recreate tables with
weasel-batch/benchmark/summarize_write_options.py; execution logs remain under build/benchmark/option*.
An initial connection-initialization binding error stopped before daily processing and was fixed by using JDBC
startup options. Subsequent code review, defaults, and monitoring contracts are described in the linked follow-up documents.
