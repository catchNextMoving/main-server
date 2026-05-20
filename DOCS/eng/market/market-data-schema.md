# Market Data Schema

## Purpose
Define the core tables for historical Binance market data ingestion and chart similarity search.

The current schema source of truth is `weasel-core/src/main/resources/db/migration/V2__create_market_data_tables.sql`.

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
Stores exchange, market type, and symbol metadata.

Main columns:

```text
id bigint PK
exchange varchar(30)
market_type varchar(30)
symbol varchar(40)
base_asset varchar(30)
quote_asset varchar(30)
status varchar(30)
created_at timestamptz
updated_at timestamptz
```

Constraints:

```text
unique (exchange, market_type, symbol)
exchange in ('BINANCE')
market_type in ('SPOT', 'USD_M_FUTURES', 'COIN_M_FUTURES')
status in ('TRADING', 'BREAK', 'HALT', 'DELISTED', 'UNKNOWN')
```

## kline_interval
Reference table for allowed kline intervals.

Main columns:

```text
code varchar(10) PK
duration_minutes integer
enabled boolean
created_at timestamptz
updated_at timestamptz
```

Initial enabled intervals:

```text
5m, 15m, 30m
1h, 2h, 4h, 6h, 8h, 12h
1d, 3d
1w
```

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
storage_path text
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
trade_count integer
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
idx_kline_candle_lookup(market_symbol_id, interval_code, open_time)
idx_kline_candle_source_file_id(source_file_id)
```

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
