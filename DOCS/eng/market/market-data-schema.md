# Market Data Schema

## Purpose
Define the core tables for historical market data ingestion and chart similarity search.

## Tables
- `market_symbol`
  - Exchange symbol metadata.
  - Unique by exchange, market type, and symbol.
- `market_data_file`
  - Source ZIP file discovery, download, and import status.
  - Tracks source URL, checksum, local or object storage path, status, row count, imported row count, and error message.
- `kline_candle`
  - Normalized OHLCV candle data.
  - Unique by exchange, market type, symbol, interval, and open time.
  - Stores both normalized timestamps and original Binance source timestamps.

## Storage Policy
- Store normalized candle data in PostgreSQL first.
- Do not store ZIP blobs in PostgreSQL.
- Consider time-based partitioning when candle volume becomes large.

## Ownership
These tables should be represented in `weasel-core` because both API and batch need to access the same market data model.

## Column Notes
- Java uses `interval`, but the database column is `interval_code` to avoid conflicting with the PostgreSQL `interval` type keyword.
- `source_time_unit` records whether the source timestamp came in milliseconds or microseconds.
