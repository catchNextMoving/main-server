# Market Data Schema

## Purpose
Define the core tables for historical Binance market data ingestion and chart similarity search.

## Tables
- `market_symbol`
  - Exchange, market type, and symbol metadata.
  - Unique by `exchange`, `market_type`, and `symbol`.
- `kline_interval`
  - Allowed kline intervals.
  - Initial enabled intervals: `5m`, `15m`, `30m`, `1h`, `2h`, `4h`, `6h`, `8h`, `12h`, `1d`, `3d`, `1w`.
- `market_data_file`
  - Source ZIP file discovery, download, and import status.
  - References `market_symbol.id` instead of repeating exchange/market/symbol strings.
- `kline_candle`
  - Normalized OHLCV candle data.
  - References `market_symbol.id`.
  - Partitioned monthly by `open_time`.
  - Stores both normalized timestamps and original Binance source timestamps.

## Candle Identity
The candle identity is:

```text
market_symbol_id + interval_code + open_time
```

`kline_candle` does not use a separate bigint surrogate id. The natural candle identity is enough for upsert and lookup.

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
