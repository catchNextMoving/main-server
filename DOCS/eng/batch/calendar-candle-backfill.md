# Weekly, monthly, and yearly candle aggregation

`1d` candles produce `1w`, `1M`, and `1y`. The catalog, range endpoint, and latest-N endpoint support all three. Monthly and yearly candles are for chart display and are excluded from similarity-search interval policies.

## Boundaries and updates

Weeks begin Monday 00:00 UTC, months begin on the first day at 00:00 UTC, and years begin January 1 at 00:00 UTC. These correspond to 09:00 KST. Months and years use actual calendar boundaries, including leap years; their `duration_minutes` is null.

A bucket is stored once at least one completed daily candle exists. Its open time remains the calendar boundary. Open/close prices come from the first/last available daily candle, high/low are extrema, and volumes and trade counts are sums. `close_time` is the last included daily close; derived source timestamps use microseconds.

Each update recomputes the whole affected period and upserts the same primary key. A historical retry reads all currently stored days in that period, so a monthly recovery cannot shrink a year to one month. Empty periods produce no rows. Listing-edge periods and periods with gaps still produce display candles, but `is_complete` becomes true only when every day of the calendar period is present. Feature generation reads only complete candles, preserving completed-week-only search. Minute, hourly, and three-day aggregates still require complete groups.

Daily automatic/manual pipelines and historical monthly recovery run `1d -> 3d,1w,1M,1y`. Previously completed pipeline records are not automatically reprocessed; use the independent aggregation job for initial backfill.

## Migration and rollout

V35 adds the intervals and completion flag. New trade counts use bigint. The existing integer column is renamed to `legacy_trade_count` and retained without rewriting historical partitions. Reads and aggregation fall back to this legacy value; new writes use `trade_count` and clear the legacy value on updated rows.

Switch the API and batch binaries together with V35. Older binaries interpret `trade_count` as integer and must not be mixed with the new schema. Check DDL lock availability and initial backfill duration for the deployment environment.

## Backfill

Use the actual first and last stored daily dates; the end date is inclusive. The dates below are examples. The local profile uses `DB_LOCAL_*` from the repository-root `.env`.

```powershell
.\gradlew.bat :weasel-batch:bootJar
java -jar weasel-batch/build/libs/weasel-batch.jar --spring.profiles.active=local --springdotenv.directory=. --job=aggregate-candles --source-interval=1d --target-intervals=1w,1M,1y --start-day=2017-08-17 --end-day=2026-08-01
```

Without filters, all Binance markets and symbols, including delisted symbols, are included. Add `--market-types=SPOT --symbols=BTCUSDT` for a single-symbol check. Use `--target-intervals=1M,1y` to omit weekly refreshes.

Multiple symbols are processed individually to allow use of the existing symbol/interval/open-time index. Progress is logged every 100 symbols. The job prepares partitions for calendar starts that precede the first source month. It neither downloads nor modifies daily candles and does not generate search features.

Day and month range options remain available. Validate bucket counts, boundaries, OHLCV, completion flags, and rerun stability against stored daily data. Candles cannot advance beyond the available completed daily data.
