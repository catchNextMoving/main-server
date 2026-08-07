# Kline Candle

## Purpose
`kline_candle` stores normalized OHLCV records used for historical chart similarity search.

## Identity
A candle is identified by:

```text
market_symbol_id + interval_code + open_time
```

`market_symbol_id` points to the generalized `market_symbol` listing catalog, which owns `listing_id`, symbol/display name, classification, exchange, and provider metadata.

`kline_candle` does not use a separate bigint surrogate id.

## Main Columns
```text
market_symbol_id
interval_code
open_time
close_time
source_open_time
source_close_time
source_time_unit
open_price
high_price
low_price
close_price
volume
quote_asset_volume
trade_count
taker_buy_base_volume
taker_buy_quote_volume
source_file_id
created_at
updated_at
```

`source_file_id` references the `market_data_file` that imported the candle.

## Binance CSV Mapping
The Binance kline CSV fields map to:

- `open_time`
- `open_price`
- `high_price`
- `low_price`
- `close_price`
- `volume`
- `close_time`
- `quote_asset_volume`
- `trade_count`
- `taker_buy_base_volume`
- `taker_buy_quote_volume`

Ignore fields that Binance marks as unused.

## Time Policy
- Java uses `Instant`.
- The database stores `open_time`, `close_time`, `created_at`, and `updated_at` as `timestamptz`.
- Treat `open_time` as the canonical candle start time.
- Use `close_time` as source metadata and validation support.
- Keep `source_open_time`, `source_close_time`, and `source_time_unit` so Binance millisecond and microsecond source data can both be audited.

## Price And Quantity Precision
Price and quantity columns are stored as PostgreSQL `numeric(38, 18)`.

Targets:

```text
open_price
high_price
low_price
close_price
volume
quote_asset_volume
taker_buy_base_volume
taker_buy_quote_volume
```

## Partition Policy
- Candles are stored in monthly range partitions by `open_time`.
- Each monthly partition contains every market type, symbol, and interval for that month.
- The batch job creates the required monthly partition before insert/upsert.

## Upsert Policy
On conflict by `market_symbol_id + interval_code + open_time`, the existing candle is updated.

Updated fields include OHLCV values, Binance source timestamps, source time unit, `source_file_id`, and `updated_at`.
