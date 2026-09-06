# Market Data Schema

## Purpose
Define the core tables for market listing catalog, historical candle ingestion, and chart similarity search. The current ingestion job is Binance-specific, while the catalog identity is provider-neutral.

The current schema source of truth is the ordered Flyway migrations, especially `V2__create_market_data_tables.sql` and `V14__generalize_market_listing_catalog.sql`.

## Shared Time Policy
- Java entities use `Instant` for time values.
- PostgreSQL stores UTC-instant fields as `timestamptz`.
- Original Binance timestamp values are also preserved in bigint columns for auditing and re-parse validation.

This applies to:

```text
open_time
close_time
created_at
updated_at
discovered_at
downloaded_at
imported_at
```

## market_symbol
Stores stable listing identity and classification metadata. The table name remains `market_symbol` to preserve existing foreign keys.

Main columns:

```text
id bigint PK
listing_id varchar(160)
display_name varchar(160)
asset_class varchar(40)
exchange varchar(30)
market_type varchar(30)
symbol varchar(40)
instrument_type varchar(60)
product_form varchar(30)
data_provider varchar(60) nullable
currency varchar(20) nullable
base_asset varchar(30)
quote_asset varchar(30)
status varchar(30)
created_at timestamptz
updated_at timestamptz
```

Constraints:

```text
unique (listing_id)
unique (exchange, market_type, symbol)
status in ('TRADING', 'BREAK', 'HALT', 'DELISTED', 'UNKNOWN')
```

`exchange` and `market_type` are open string classifications; Binance-only check constraints were removed. `symbol` is a string so exchange codes such as Korean `005930` retain leading zeroes. Existing Binance rows keep their listing ID formats and are backfilled as `crypto` with exact instrument type and `cash`/`derivative` product form.

## kline_interval
Reference table for allowed kline intervals.

Main columns:

```text
code varchar(10) PK
duration_minutes integer nullable
enabled boolean
created_at timestamptz
updated_at timestamptz
```

Initial enabled intervals:

```text
5m, 15m, 30m
1h, 2h, 4h, 6h, 8h, 12h
1d, 3d
1w, 1M, 1y
```

Monthly/yearly `duration_minutes` is null; their boundaries follow the UTC calendar. Fixed-duration intervals retain positive minute values.

## market_data_file
Stores Binance ZIP-file-level ingestion plans and processing status.

`market_data_file` references `market_symbol.id` instead of repeating exchange/market/symbol strings.

Main columns:

```text
id bigint PK
market_symbol_id bigint FK -> market_symbol(id)
data_type varchar(30)
interval_code varchar(10) FK -> kline_interval(code)
period_type varchar(10)
period_start date
source_url text
checksum varchar(128)
checksum_algorithm varchar(20)
file_size_bytes bigint
status varchar(30)
row_count integer
imported_row_count integer
error_message text
discovered_at timestamptz
downloaded_at timestamptz
imported_at timestamptz
created_at timestamptz
updated_at timestamptz
```

Constraints:

```text
unique (market_symbol_id, data_type, interval_code, period_type, period_start)
data_type in ('KLINES')
period_type in ('DAILY', 'MONTHLY')
status in ('DISCOVERED', 'DOWNLOADED', 'IMPORTING', 'IMPORTED', 'FAILED', 'SKIPPED')
```

Indexes:

```text
idx_market_data_file_status(status, period_start)
idx_market_data_file_symbol_interval(market_symbol_id, interval_code, period_start)
```

## kline_candle
Stores normalized OHLCV candle data.

The candle identity is:

```text
market_symbol_id + interval_code + open_time
```

`kline_candle` does not use a separate bigint surrogate id. The natural candle identity is enough for upsert and lookup.

When `trade_count` is null, reads use `legacy_trade_count`. New ingestion and aggregation write bigint counts. Weekly/monthly/yearly candles have `is_complete=true` only when every daily candle is present; forming or incomplete periods are still stored for display. See [aggregation and backfill policy](../batch/calendar-candle-backfill.md).

Main columns:

```text
market_symbol_id bigint FK -> market_symbol(id)
interval_code varchar(10) FK -> kline_interval(code)
open_time timestamptz
close_time timestamptz
source_open_time bigint
source_close_time bigint
source_time_unit varchar(20)
open_price numeric(38, 18)
high_price numeric(38, 18)
low_price numeric(38, 18)
close_price numeric(38, 18)
volume numeric(38, 18)
quote_asset_volume numeric(38, 18)
trade_count bigint nullable
legacy_trade_count integer nullable
is_complete boolean not null default true
taker_buy_base_volume numeric(38, 18)
taker_buy_quote_volume numeric(38, 18)
source_file_id bigint FK -> market_data_file(id)
created_at timestamptz
updated_at timestamptz
```

Constraints:

```text
primary key (market_symbol_id, interval_code, open_time)
source_time_unit in ('MILLISECONDS', 'MICROSECONDS')
```

Indexes:

```text
idx_kline_candle_source_file_id(source_file_id)
```

Symbol, interval, and time lookups use the primary-key index with the same column order. V20 removes the
redundant `idx_kline_candle_lookup` index.

## Partition Policy
- `kline_candle` is a range-partitioned table by `open_time`.
- Partitions are monthly.
- Each monthly partition contains all market types, symbols, and intervals for that month.
- The batch job creates the needed monthly partition before inserting candles.

## Storage Policy
- Store normalized candle data in PostgreSQL first.
- Do not store ZIP blobs in PostgreSQL.
- Store ZIP metadata in `market_data_file`.
- If similarity search becomes too slow at scale, add a separate feature/vector/search storage layer later.

## Column Notes
- Java uses `interval`, but the database column is `interval_code` to avoid conflicting with the PostgreSQL `interval` type keyword.
- `source_time_unit` records whether the source timestamp came in milliseconds or microseconds.
